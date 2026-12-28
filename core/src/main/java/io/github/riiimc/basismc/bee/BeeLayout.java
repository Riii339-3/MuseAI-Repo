package io.github.riiimc.basismc.bee;

/**
 * BEE のレイアウト計算（U-17 / Phase 3 の P3-1）。Minecraft にもローダーにも依存しない。
 *
 * <p>`docs/reference/bee-format.md` §1 の規則だけを扱う:
 * <ul>
 *   <li>リモート形式: 先頭 8 バイト（リトルエンディアン Int64）= Connector のバイト長</li>
 *   <li>ディスクキャッシュ形式: 先頭 4 バイト（リトルエンディアン Int32）</li>
 *   <li>Section は Connector の直後から隙間なく並び、長さは暗号化後の {@code EndByte}</li>
 * </ul>
 *
 * <p><b>例外を投げない</b>。壊れた入力は戻り値のコードで返し、利用者向けの文言は
 * {@link #MESSAGE} の 1 文に固定する。復号はここでは扱わない（Phase 5）。
 */
public final class BeeLayout {

    /** リモート形式のヘッダ長。 */
    public static final int REMOTE_HEADER_BYTES = 8;
    /** ディスクキャッシュ形式のヘッダ長。 */
    public static final int DISK_HEADER_BYTES = 4;
    /** Connector の上限（64 MiB）。 */
    public static final long MAX_CONNECTOR_BYTES = 64L * 1024 * 1024;
    /** Section の上限（4 GiB）。 */
    public static final long MAX_SECTION_BYTES = 4L * 1024 * 1024 * 1024;
    /** 復号後の上限（.NET の byte[] 上限由来）。 */
    public static final long MAX_PLAINTEXT_BYTES = 2_147_483_591L;
    /** 利用者へ出す唯一の文言。 */
    public static final String MESSAGE = "破損または非対応の BEE です。";

    public static final int OK = 0;
    /** ヘッダが足りない。 */
    public static final int ERR_SHORT = -1;
    /** Connector 長が負・上限超過・ファイル長超過。 */
    public static final int ERR_CONNECTOR = -2;
    /** Section 長が負・上限超過。 */
    public static final int ERR_SECTION = -3;
    /** Section がファイル長を超える（切り詰められている）。 */
    public static final int ERR_RANGE = -4;
    /** 件数が多い。 */
    public static final int ERR_COUNT = -5;

    /** Section の本数の上限（防御）。 */
    public static final int MAX_SECTIONS = 4096;

    /** 1 本の Section の範囲（両端を含む）。 */
    public record Range(long start, long end) {
        public long length() {
            return end - start + 1;
        }
    }

    /** 読み取り結果。 */
    public record Result(int code, long connectorLength, long connectorStart, long connectorEnd,
            Range[] sections) {

        /** 成功したか。 */
        public boolean ok() {
            return code == OK;
        }

        /** 利用者向けの文言（成功時は `null`）。 */
        public String message() {
            return code == OK ? null : MESSAGE;
        }
    }

    private BeeLayout() {
    }

    /** リモート形式のヘッダ（8 バイト）から Connector の長さを読む。 */
    public static long remoteConnectorLength(byte[] header) {
        if (header == null || header.length < REMOTE_HEADER_BYTES) {
            return -1L;
        }
        long value = 0L;
        for (int i = 0; i < REMOTE_HEADER_BYTES; i++) {
            value |= (header[i] & 0xFFL) << (8 * i);
        }
        return value;
    }

    /** ディスクキャッシュ形式のヘッダ（4 バイト）から Connector の長さを読む。 */
    public static long diskConnectorLength(byte[] header) {
        if (header == null || header.length < DISK_HEADER_BYTES) {
            return -1L;
        }
        long value = 0L;
        for (int i = 0; i < DISK_HEADER_BYTES; i++) {
            value |= (header[i] & 0xFFL) << (8 * i);
        }
        return value;
    }

    /**
     * リモート形式のレイアウトを計算する。
     *
     * <p>{@code EndByte} の上限は 4 GiB であり、{@code int} では表現できない値もあり得るため
     * `long[]` で受ける。Basis の `DownloadBEEEx` は `EndByte <= 0` を不正として拒否する。
     * Connector だけを検証したい場合は `sectionEndBytes` に `null` を渡す。
     *
     * @param header   先頭 8 バイト以上
     * @param fileLength ファイル全体のバイト数
     * @param sectionEndBytes Connector に並ぶ Section の長さ（暗号化後）
     */
    public static Result readRemote(byte[] header, long fileLength, long[] sectionEndBytes) {
        return read(header, fileLength, sectionEndBytes, REMOTE_HEADER_BYTES);
    }

    /** ディスクキャッシュ形式のレイアウトを計算する。 */
    public static Result readDisk(byte[] header, long fileLength, long[] sectionEndBytes) {
        return read(header, fileLength, sectionEndBytes, DISK_HEADER_BYTES);
    }

    private static Result read(byte[] header, long fileLength, long[] sectionEndBytes, int headerBytes) {
        if (header == null || header.length < headerBytes) {
            return fail(ERR_SHORT);
        }
        if (fileLength < headerBytes || fileLength > Long.MAX_VALUE / 2) {
            return fail(ERR_RANGE);
        }
        long connectorLength = headerBytes == REMOTE_HEADER_BYTES
                ? remoteConnectorLength(header)
                : diskConnectorLength(header);
        if (connectorLength <= 0 || connectorLength > MAX_CONNECTOR_BYTES
                || connectorLength > fileLength - headerBytes) {
            return fail(ERR_CONNECTOR);
        }
        long connectorStart = headerBytes;
        long connectorEnd = headerBytes + connectorLength - 1;
        if (sectionEndBytes == null) {
            return new Result(OK, connectorLength, connectorStart, connectorEnd, new Range[0]);
        }
        if (sectionEndBytes.length > MAX_SECTIONS) {
            return fail(ERR_COUNT);
        }
        Range[] ranges = new Range[sectionEndBytes.length];
        long cursor = connectorEnd;
        for (int i = 0; i < sectionEndBytes.length; i++) {
            long length = sectionEndBytes[i];
            // Basis の DownloadBEEEx は EndByte <= 0 を拒否する（0 長の Section は存在しない）。
            if (length <= 0 || length > MAX_SECTION_BYTES) {
                return fail(ERR_SECTION);
            }
            long start = cursor + 1;
            long end = start + length - 1;
            if (end > fileLength - 1) {
                return fail(ERR_RANGE);
            }
            ranges[i] = new Range(start, end);
            cursor = end;
        }
        return new Result(OK, connectorLength, connectorStart, connectorEnd, ranges);
    }

    private static Result fail(int code) {
        return new Result(code, -1L, -1L, -1L, new Range[0]);
    }
}

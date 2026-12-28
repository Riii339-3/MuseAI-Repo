package io.github.riiimc.basismc.bee;

import java.util.Arrays;
import java.util.List;
import java.util.zip.CRC32;

/**
 * リモート形式 BEE（Int64 LE ヘッダ）の切り出しと復号。
 *
 * <p>形式は {@code docs/reference/bee-format.md} §1〜2 の通り、各ブロックが独立した
 * `[salt 16][IV 16][AES-256-CBC/PKCS7 暗号文]` である。ファイル全体を 1 本の CBC
 * ストリームとして復号してはならない（Connector の直後から意味を失う）。
 * 処理順は Basis の `DownloadBEEEx` に合わせる: ヘッダ → Connector ブロックだけを
 * 復号して Section 表を読む → `EndByte`（暗号化後の長さ）の累積で各 Section の
 * 範囲を計算する → 必要な Section だけを切り出して復号する。
 *
 * <p>Section の復号では、暗号化された AssetBundle 部分だけを取り出してから復号する
 * （Basis の `BasisEncryptionToData.AssetBundlePart` と同じ順序）。`AssetBundleEndByte`
 * は<b>暗号化後の</b> AssetBundle ブロックの長さであり、復号後の平文長ではない。
 * 後続するグラフィックス状態ペイロードは独立に暗号化されている。
 * ペイロードは {@code GraphicsStatePayloads} の暗号化側オフセットで切り出し、
 * 同じ手順で単独に復号できる（Minecraft では Unity 向け PSO として利用しないが、
 * 切り分けと検証のために切り出し・復号を用意する）。
 *
 * <p>例外は投げない。失敗はコードで返し、利用者向け文言は {@link BeeLayout#MESSAGE} の
 * 1 文に固定する。ディスクキャッシュ形式（Int32 ヘッダ）はここでは扱わない。
 * キャッシュには選択された 1 Section しか入っていないため、呼び出し側が
 * プラットフォームを明示する必要がある（仕様書 §1.1）。
 */
public final class BeeFile {

    public static final int OK = 0;
    /** ファイルが null / 短すぎる。 */
    public static final int ERR_FILE = -1;
    /** レイアウト不正（Connector 長・Section 長・範囲）。 */
    public static final int ERR_LAYOUT = -2;
    /** Connector の復号または JSON 解釈に失敗。 */
    public static final int ERR_CONNECTOR = -3;
    /** Section の範囲・添字・切り出しが不正。 */
    public static final int ERR_SECTION = -4;
    /** Section の復号に失敗（パスワード違い・改竄・パディング不正）。 */
    public static final int ERR_DECRYPT = -5;
    /** パスワードが空。 */
    public static final int ERR_PASSWORD = -6;
    /** 宣言された CRC32 と復号結果が一致しない。 */
    public static final int ERR_CRC = -7;

    /** `openRemote` の結果（失敗時は `connector` / `layout` は `null`）。 */
    public record Opened(int code, BeeConnector.Result connector, BeeLayout.Result layout) {
        public boolean ok() {
            return code == OK;
        }

        public String message() {
            return code == OK ? null : BeeLayout.MESSAGE;
        }
    }

    /** 暗号化ブロックの切り出し結果（失敗時は `bytes` は空）。 */
    public record Slice(int code, byte[] bytes) {
        public Slice {
            bytes = bytes == null ? new byte[0] : bytes.clone();
        }

        public boolean ok() {
            return code == OK;
        }

        public String message() {
            return code == OK ? null : BeeLayout.MESSAGE;
        }

        @Override
        public byte[] bytes() {
            return bytes.clone();
        }
    }

    /** 復号結果（失敗時は `plain` は空）。 */
    public record Result(int code, byte[] plain) {
        public Result {
            plain = plain == null ? new byte[0] : plain.clone();
        }

        public boolean ok() {
            return code == OK;
        }

        public String message() {
            return code == OK ? null : BeeLayout.MESSAGE;
        }

        @Override
        public byte[] plain() {
            return plain.clone();
        }
    }

    /**
     * `loadSelected` の結果（失敗時は `connector` / `layout` は `null`、`plain` は空）。
     * `sectionIndex` は成功時、復号した AssetBundle の Section の添字。
     */
    public record Loaded(int code, BeeConnector.Result connector, BeeLayout.Result layout,
            int sectionIndex, byte[] plain) {
        public Loaded {
            plain = plain == null ? new byte[0] : plain.clone();
        }

        public boolean ok() {
            return code == OK;
        }

        public String message() {
            return code == OK ? null : BeeLayout.MESSAGE;
        }

        @Override
        public byte[] plain() {
            return plain.clone();
        }
    }

    private BeeFile() {
    }

    /**
     * リモート形式のファイルから Connector を復号して読み、Section の範囲まで確定する。
     * Section 自体は復号しない。
     */
    public static Opened openRemote(byte[] file, String password) {
        if (file == null || file.length < BeeLayout.REMOTE_HEADER_BYTES) {
            return new Opened(ERR_FILE, null, null);
        }
        byte[] header = Arrays.copyOf(file, BeeLayout.REMOTE_HEADER_BYTES);
        BeeLayout.Result head = BeeLayout.readRemote(header, file.length, (long[]) null);
        if (!head.ok()) {
            return new Opened(ERR_LAYOUT, null, null);
        }
        int connectorLength = (int) head.connectorLength();
        byte[] connectorBlock = Arrays.copyOfRange(file,
                (int) head.connectorStart(), (int) head.connectorStart() + connectorLength);
        BeeCipher.Result cipher = BeeCipher.decrypt(connectorBlock, password);
        if (!cipher.ok()) {
            return new Opened(cipher.code() == BeeCipher.ERR_PASSWORD ? ERR_PASSWORD : ERR_CONNECTOR,
                    null, null);
        }
        BeeConnector.Result connector = BeeConnector.read(cipher.plain());
        if (!connector.ok() || connector.sections().isEmpty()) {
            return new Opened(ERR_CONNECTOR, null, null);
        }
        long[] endBytes = new long[connector.sections().size()];
        for (int i = 0; i < endBytes.length; i++) {
            endBytes[i] = connector.sections().get(i).endByte();
        }
        BeeLayout.Result layout = BeeLayout.readRemote(header, file.length, endBytes);
        if (!layout.ok()) {
            return new Opened(ERR_LAYOUT, null, null);
        }
        return new Opened(OK, connector, layout);
    }

    /**
     * 選択規則で選ばれる Section の添字（{@link BeeConnector#select} と同じ規則）。
     * 選ばれなければ `-1`。
     */
    public static int selectedIndex(Opened opened, List<String> platformNames) {
        if (opened == null || !opened.ok()) {
            return -1;
        }
        BeeConnector.Section selected = BeeConnector.select(opened.connector().sections(), platformNames);
        if (selected == null) {
            return -1;
        }
        List<BeeConnector.Section> sections = opened.connector().sections();
        for (int i = 0; i < sections.size(); i++) {
            if (sections.get(i) == selected) {
                return i;
            }
        }
        return -1;
    }

    /** ファイル内から暗号化されたままの Section ブロックを切り出す（コピーを返す）。 */
    public static Slice sectionBlock(byte[] file, Opened opened, int index) {
        if (file == null || opened == null || !opened.ok()) {
            return new Slice(ERR_SECTION, new byte[0]);
        }
        BeeLayout.Range[] ranges = opened.layout().sections();
        if (index < 0 || index >= ranges.length) {
            return new Slice(ERR_SECTION, new byte[0]);
        }
        BeeLayout.Range range = ranges[index];
        if (range.start() < 0 || range.end() < range.start() || range.end() >= file.length) {
            return new Slice(ERR_SECTION, new byte[0]);
        }
        byte[] block = Arrays.copyOfRange(file, (int) range.start(), (int) range.end() + 1);
        return new Slice(OK, block);
    }

    /**
     * Section から暗号化された AssetBundle 部分だけを取り出す。
     * `AssetBundleEndByte` が正のときは暗号化側の先頭からその長さまでを切り出し、
     * `0` のときは Section 全体を対象とする。
     */
    public static Slice assetBundleBlock(byte[] encryptedSection, BeeConnector.Section section) {
        if (encryptedSection == null || section == null) {
            return new Slice(ERR_SECTION, new byte[0]);
        }
        long length = section.assetBundleEndByte() > 0
                ? section.assetBundleEndByte()
                : encryptedSection.length;
        if (length <= 0 || length > encryptedSection.length) {
            return new Slice(ERR_SECTION, new byte[0]);
        }
        return new Slice(OK, Arrays.copyOf(encryptedSection, (int) length));
    }

    /**
     * 暗号化された Section（または Range で取得した部分バイト列）を復号し、
     * AssetBundle 平文だけを返す。
     */
    public static Result decryptSectionBlock(byte[] encryptedSection, BeeConnector.Section section,
            String password) {
        Slice part = assetBundleBlock(encryptedSection, section);
        if (!part.ok()) {
            return new Result(ERR_SECTION, new byte[0]);
        }
        BeeCipher.Result cipher = BeeCipher.decrypt(part.bytes(), password);
        if (!cipher.ok()) {
            int code = cipher.code() == BeeCipher.ERR_PASSWORD ? ERR_PASSWORD : ERR_DECRYPT;
            return new Result(code, new byte[0]);
        }
        return new Result(OK, cipher.plain());
    }

    /** ファイル内の Section を切り出して AssetBundle 平文を復号する。 */
    public static Result decryptSection(byte[] file, Opened opened, int index, String password) {
        Slice block = sectionBlock(file, opened, index);
        if (!block.ok()) {
            return new Result(ERR_SECTION, new byte[0]);
        }
        BeeConnector.Section section = opened.connector().sections().get(index);
        return decryptSectionBlock(block.bytes(), section, password);
    }

    /**
     * 宣言された CRC32（`AssetBundleCRC`）と平文の一致を検証する。
     * Basis は Unity のローダーに検証させるが、Unity の無い BasisMC では自前で検証する。
     * CRC が `0`（宣言なし）の場合は検証せず成功とする。平文が `null` の場合は失敗とする。
     */
    public static int verifyAssetBundleCrc(BeeConnector.Section section, byte[] plain) {
        if (section == null || plain == null) {
            return ERR_SECTION;
        }
        long declared = section.assetBundleCrc();
        if (declared == 0L) {
            return OK;
        }
        CRC32 crc = new CRC32();
        crc.update(plain, 0, plain.length);
        return crc.getValue() == declared ? OK : ERR_CRC;
    }

    /**
     * ファイルを開き、プラットフォーム選択で選ばれた Section の AssetBundle を復号する。
     * ローダー側が最初に呼ぶ一括入口。選ばれる Section が無ければ `ERR_SECTION`。
     */
    public static Loaded loadSelected(byte[] file, String password, List<String> platformNames) {
        Opened opened = openRemote(file, password);
        if (!opened.ok()) {
            return new Loaded(opened.code(), null, null, -1, new byte[0]);
        }
        int index = selectedIndex(opened, platformNames);
        if (index < 0) {
            return new Loaded(ERR_SECTION, opened.connector(), opened.layout(), -1, new byte[0]);
        }
        Result result = decryptSection(file, opened, index, password);
        if (!result.ok()) {
            return new Loaded(result.code(), opened.connector(), opened.layout(), index, new byte[0]);
        }
        return new Loaded(OK, opened.connector(), opened.layout(), index, result.plain());
    }

    /**
     * グラフィックス状態ペイロードを選択する（Basis の
     * `BasisEncryptionToData.TryGetEmbeddedGraphicsStatePart` と同じ規則）。
     * `GraphicsAPI` と `RuntimePlatform` は大小を区別せず、`QualityLevelName` は区別する。
     * `RuntimePlatform` / `QualityLevelName` が空欄の宣言はどの要求にも一致する。
     * 一致する最初のものを返し、無ければ `null`。
     */
    public static BeeConnector.GraphicsStatePayload selectGraphicsStatePayload(
            BeeConnector.Section section, String graphicsApi, String runtimePlatform,
            String qualityLevelName) {
        if (section == null || graphicsApi == null) {
            return null;
        }
        for (BeeConnector.GraphicsStatePayload payload : section.graphicsStatePayloads()) {
            if (payload == null || payload.length() <= 0
                    || !graphicsApi.equalsIgnoreCase(payload.graphicsApi())) {
                continue;
            }
            String platform = payload.runtimePlatform();
            if (platform != null && !platform.isEmpty()
                    && !platform.equalsIgnoreCase(runtimePlatform)) {
                continue;
            }
            String quality = payload.qualityLevelName();
            if (quality != null && !quality.isEmpty() && !quality.equals(qualityLevelName)) {
                continue;
            }
            return payload;
        }
        return null;
    }

    /** 暗号化された Section からグラフィックス状態ペイロードを切り出す（コピーを返す）。 */
    public static Slice graphicsStateBlock(byte[] encryptedSection,
            BeeConnector.GraphicsStatePayload payload) {
        if (encryptedSection == null || payload == null) {
            return new Slice(ERR_SECTION, new byte[0]);
        }
        long offset = payload.offset();
        long length = payload.length();
        if (offset < 0L || length <= 0L || offset > encryptedSection.length
                || length > (long) encryptedSection.length - offset) {
            return new Slice(ERR_SECTION, new byte[0]);
        }
        byte[] block = Arrays.copyOfRange(encryptedSection, (int) offset, (int) (offset + length));
        return new Slice(OK, block);
    }

    /** 暗号化された Section からグラフィックス状態ペイロードだけを切り出して復号する。 */
    public static Result decryptGraphicsStateBlock(byte[] encryptedSection,
            BeeConnector.GraphicsStatePayload payload, String password) {
        Slice part = graphicsStateBlock(encryptedSection, payload);
        if (!part.ok()) {
            return new Result(ERR_SECTION, new byte[0]);
        }
        BeeCipher.Result cipher = BeeCipher.decrypt(part.bytes(), password);
        if (!cipher.ok()) {
            int code = cipher.code() == BeeCipher.ERR_PASSWORD ? ERR_PASSWORD : ERR_DECRYPT;
            return new Result(code, new byte[0]);
        }
        return new Result(OK, cipher.plain());
    }

    /** ファイル内の Section からグラフィックス状態ペイロードを切り出して復号する。 */
    public static Result decryptGraphicsState(byte[] file, Opened opened, int index,
            BeeConnector.GraphicsStatePayload payload, String password) {
        Slice block = sectionBlock(file, opened, index);
        if (!block.ok()) {
            return new Result(ERR_SECTION, new byte[0]);
        }
        return decryptGraphicsStateBlock(block.bytes(), payload, password);
    }
}

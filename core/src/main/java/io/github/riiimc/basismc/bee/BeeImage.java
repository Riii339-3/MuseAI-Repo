package io.github.riiimc.basismc.bee;

/**
 * BEE の中の画像（PNG）の下調べ（Phase 3）。復号は Phase 5 なので、ここでは<b>復号済みのバイト列</b>を受ける。
 *
 * <p>寸法だけを読んで、描画側へ渡してよいかを決める。実際の展開（`NativeImage`）はノード側で行う。
 * 例外は投げない。
 */
public final class BeeImage {

    /** PNG のシグネチャ（8 バイト）。 */
    private static final byte[] SIGNATURE = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n'};

    /** IHDR までの最小長（8 + 4 長さ + 4 型 + 13 データ + 4 CRC）。 */
    public static final int MIN_BYTES = 33;

    /** 一辺の上限（これを超える画像は描画しない）。 */
    public static final int MAX_SIDE = 8192;

    public static final int OK = 0;
    /** 短すぎる。 */
    public static final int ERR_SHORT = -1;
    /** PNG でない。 */
    public static final int ERR_SIGNATURE = -2;
    /** IHDR が無い・壊れている。 */
    public static final int ERR_IHDR = -3;
    /** 寸法が 0 か上限超え。 */
    public static final int ERR_SIZE = -4;

    /** 下調べの結果（失敗時は `width`/`height` が 0）。 */
    public record Result(int code, int width, int height) {
        public boolean ok() {
            return code == OK;
        }

        public String message() {
            return code == OK ? null : BeeLayout.MESSAGE;
        }
    }

    private BeeImage() {
    }

    /** PNG のバイト列から寸法を読む（展開しない）。 */
    public static Result inspect(byte[] png) {
        if (png == null || png.length < MIN_BYTES) {
            return new Result(ERR_SHORT, 0, 0);
        }
        for (int i = 0; i < SIGNATURE.length; i++) {
            if (png[i] != SIGNATURE[i]) {
                return new Result(ERR_SIGNATURE, 0, 0);
            }
        }
        // 最初のチャンクは必ず IHDR。
        if (png[12] != 'I' || png[13] != 'H' || png[14] != 'D' || png[15] != 'R') {
            return new Result(ERR_IHDR, 0, 0);
        }
        long width = readInt(png, 16);
        long height = readInt(png, 20);
        if (width <= 0L || height <= 0L || width > MAX_SIDE || height > MAX_SIDE) {
            return new Result(ERR_SIZE, 0, 0);
        }
        return new Result(OK, (int) width, (int) height);
    }

    private static long readInt(byte[] bytes, int offset) {
        return ((long) (bytes[offset] & 0xFF) << 24)
                | ((long) (bytes[offset + 1] & 0xFF) << 16)
                | ((long) (bytes[offset + 2] & 0xFF) << 8)
                | (bytes[offset + 3] & 0xFF);
    }
}

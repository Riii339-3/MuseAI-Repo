package io.github.riiimc.basismc.bee;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** 画像の下調べ（Phase 3）。 */
class BeeImageTest {

    /** 最小限の PNG ヘッダ（IHDR まで）を作る。 */
    private static byte[] header(int width, int height) {
        byte[] bytes = new byte[BeeImage.MIN_BYTES];
        byte[] signature = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n'};
        System.arraycopy(signature, 0, bytes, 0, 8);
        // 長さ 13（ビッグエンディアン）
        bytes[8] = 0;
        bytes[9] = 0;
        bytes[10] = 0;
        bytes[11] = 13;
        bytes[12] = 'I';
        bytes[13] = 'H';
        bytes[14] = 'D';
        bytes[15] = 'R';
        writeInt(bytes, 16, width);
        writeInt(bytes, 20, height);
        return bytes;
    }

    private static void writeInt(byte[] bytes, int offset, int value) {
        bytes[offset] = (byte) (value >>> 24);
        bytes[offset + 1] = (byte) (value >>> 16);
        bytes[offset + 2] = (byte) (value >>> 8);
        bytes[offset + 3] = (byte) value;
    }

    @Test
    void readsDimensions() {
        BeeImage.Result result = BeeImage.inspect(header(64, 64));
        assertTrue(result.ok());
        assertEquals(64, result.width());
        assertEquals(64, result.height());
        assertTrue(result.message() == null);
        // 64 の倍数でなくても寸法は読める（描画側の都合で決める）。
        assertEquals(512, BeeImage.inspect(header(512, 256)).width());
    }

    @Test
    void rejectsNonPng() {
        assertEquals(BeeImage.ERR_SHORT, BeeImage.inspect(null).code());
        assertEquals(BeeImage.ERR_SHORT, BeeImage.inspect(new byte[4]).code());
        byte[] jpeg = header(64, 64);
        jpeg[1] = 'J';
        assertEquals(BeeImage.ERR_SIGNATURE, BeeImage.inspect(jpeg).code());
        byte[] noIhdr = header(64, 64);
        noIhdr[12] = 'X';
        assertEquals(BeeImage.ERR_IHDR, BeeImage.inspect(noIhdr).code());
        // 失敗時の文言は固定。
        assertEquals(BeeLayout.MESSAGE, BeeImage.inspect(null).message());
    }

    @Test
    void rejectsBadSizes() {
        assertEquals(BeeImage.ERR_SIZE, BeeImage.inspect(header(0, 64)).code());
        assertEquals(BeeImage.ERR_SIZE, BeeImage.inspect(header(64, 0)).code());
        assertEquals(BeeImage.ERR_SIZE, BeeImage.inspect(header(BeeImage.MAX_SIDE + 1, 64)).code());
        assertEquals(BeeImage.ERR_SIZE, BeeImage.inspect(header(-1, 64)).code());
        assertTrue(BeeImage.inspect(header(BeeImage.MAX_SIDE, BeeImage.MAX_SIDE)).ok());
    }
}

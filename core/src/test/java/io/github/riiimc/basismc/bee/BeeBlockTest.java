package io.github.riiimc.basismc.bee;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

/** 暗号化ブロックの外枠（Phase 3 / P3-1）。 */
class BeeBlockTest {

    private static byte[] block(int cipherLength) {
        byte[] value = new byte[BeeBlock.SALT_BYTES + BeeBlock.IV_BYTES + cipherLength];
        for (int i = 0; i < value.length; i++) {
            value[i] = (byte) i;
        }
        return value;
    }

    @Test
    void acceptsAlignedBlocks() {
        assertEquals(BeeBlock.OK, BeeBlock.check(block(16)));
        assertEquals(BeeBlock.OK, BeeBlock.check(block(64)));
        byte[] value = block(32);
        assertEquals(16, BeeBlock.salt(value).length);
        assertEquals(16, BeeBlock.iv(value).length);
        assertEquals(32, BeeBlock.ciphertext(value).length);
        // 切り出しの中身が仕様の並びどおり。
        assertEquals((byte) 0, BeeBlock.salt(value)[0]);
        assertEquals((byte) 16, BeeBlock.iv(value)[0]);
        assertEquals((byte) 32, BeeBlock.ciphertext(value)[0]);
    }

    @Test
    void rejectsBrokenEnvelopes() {
        assertEquals(BeeBlock.ERR_SHORT, BeeBlock.check(null));
        assertEquals(BeeBlock.ERR_SHORT, BeeBlock.check(new byte[0]));
        assertEquals(BeeBlock.ERR_SHORT, BeeBlock.check(new byte[BeeBlock.MIN_BYTES - 1]));
        // 最小長は超えるが 16 の倍数でない（15/1 は最小長に満たないので SHORT になる）。
        assertEquals(BeeBlock.ERR_ALIGN, BeeBlock.check(block(17)));
        assertEquals(BeeBlock.ERR_ALIGN, BeeBlock.check(block(31)));
        assertEquals(BeeBlock.ERR_SHORT, BeeBlock.check(block(15)));
        // 切り出しは不正な外枠で例外（利用者向け文言は固定）。
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> BeeBlock.salt(new byte[3]));
        assertEquals(BeeLayout.MESSAGE, error.getMessage());
    }
}

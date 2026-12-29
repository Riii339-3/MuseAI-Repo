package io.github.riiimc.basismc.bee;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

/** 復号（Phase 5 の最小部分）。 */
class BeeCipherTest {

    private static final byte[] SALT = new byte[16];
    private static final byte[] IV = new byte[16];

    static {
        for (int i = 0; i < 16; i++) {
            SALT[i] = (byte) (i + 1);
            IV[i] = (byte) (16 - i);
        }
    }

    @Test
    void roundTripsJson() throws Exception {
        byte[] plain = "{\"Value\":{\"UniqueVersion\":\"v1\"}}".getBytes(StandardCharsets.UTF_8);
        byte[] block = BeeCipher.encryptForTest(plain, "correct horse", SALT, IV);
        BeeCipher.Result result = BeeCipher.decrypt(block, "correct horse");
        assertEquals(true, result.ok());
        assertArrayEquals(plain, result.plain());
        assertEquals(null, result.message());
    }

    @Test
    void rejectsWrongPasswordAndBrokenBlock() throws Exception {
        byte[] plain = "hello".getBytes(StandardCharsets.UTF_8);
        byte[] block = BeeCipher.encryptForTest(plain, "pw", SALT, IV);
        assertEquals(BeeCipher.ERR_DECRYPT, BeeCipher.decrypt(block, "PW").code());
        assertEquals(BeeCipher.ERR_DECRYPT, BeeCipher.decrypt(block, "p").code());
        assertEquals(BeeCipher.ERR_PASSWORD, BeeCipher.decrypt(block, "").code());
        assertEquals(BeeCipher.ERR_PASSWORD, BeeCipher.decrypt(block, null).code());
        assertEquals(BeeCipher.ERR_BLOCK, BeeCipher.decrypt(new byte[8], "pw").code());
        assertEquals(BeeCipher.ERR_BLOCK, BeeCipher.decrypt(null, "pw").code());
        // 改竄（1 バイト変える）はパディング不正で弾かれる。
        byte[] tampered = block.clone();
        tampered[tampered.length - 1] ^= 0x01;
        assertEquals(BeeCipher.ERR_DECRYPT, BeeCipher.decrypt(tampered, "pw").code());
        assertEquals(BeeLayout.MESSAGE, BeeCipher.decrypt(null, "pw").message());
    }

    @Test
    void sameInputGivesSameOutput() throws Exception {
        byte[] plain = "abc".getBytes(StandardCharsets.UTF_8);
        byte[] a = BeeCipher.encryptForTest(plain, "pw", SALT, IV);
        byte[] b = BeeCipher.encryptForTest(plain, "pw", SALT, IV);
        assertArrayEquals(a, b);
        assertArrayEquals(BeeCipher.derive("pw", SALT), BeeCipher.derive("pw", SALT));
    }
}

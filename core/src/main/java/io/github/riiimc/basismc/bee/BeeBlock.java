package io.github.riiimc.basismc.bee;

/**
 * BEE の暗号化ブロックの外枠（U-17 / Phase 3 の P3-1）。復号はしない。
 *
 * <p>1 ブロックは {@code [salt 16][IV 16][ciphertext]}（AES-256-CBC/PKCS7、仕様 §2）。
 * ここでは<b>形の検査と切り出しだけ</b>を行い、鍵導出や復号は Phase 5 に回す。
 * 例外は投げず、コードで返す。
 */
public final class BeeBlock {

    /** salt の長さ。 */
    public static final int SALT_BYTES = 16;
    /** IV の長さ。 */
    public static final int IV_BYTES = 16;
    /** AES のブロック長。 */
    public static final int CIPHER_BLOCK_BYTES = 16;
    /** 外枠の最小長（salt + IV + 1 ブロック）。 */
    public static final int MIN_BYTES = SALT_BYTES + IV_BYTES + CIPHER_BLOCK_BYTES;

    public static final int OK = 0;
    /** null か短すぎる。 */
    public static final int ERR_SHORT = -1;
    /** 暗号文が空、または 16 バイトの倍数でない。 */
    public static final int ERR_ALIGN = -2;
    /** 復号後の上限を超える。 */
    public static final int ERR_TOO_LARGE = -3;

    private BeeBlock() {
    }

    /** 外枠として妥当か。 */
    public static int check(byte[] block) {
        if (block == null || block.length < MIN_BYTES) {
            return ERR_SHORT;
        }
        int cipherLength = block.length - SALT_BYTES - IV_BYTES;
        if (cipherLength <= 0 || cipherLength % CIPHER_BLOCK_BYTES != 0) {
            return ERR_ALIGN;
        }
        // PKCS7 なので平文は暗号文以下。上限は復号後の 2 GiB 制限に合わせる。
        if (cipherLength > BeeLayout.MAX_PLAINTEXT_BYTES + CIPHER_BLOCK_BYTES) {
            return ERR_TOO_LARGE;
        }
        return OK;
    }

    /** salt を切り出す。 */
    public static byte[] salt(byte[] block) {
        requireOk(block);
        byte[] salt = new byte[SALT_BYTES];
        System.arraycopy(block, 0, salt, 0, SALT_BYTES);
        return salt;
    }

    /** IV を切り出す。 */
    public static byte[] iv(byte[] block) {
        requireOk(block);
        byte[] iv = new byte[IV_BYTES];
        System.arraycopy(block, SALT_BYTES, iv, 0, IV_BYTES);
        return iv;
    }

    /** 暗号文を切り出す（パディングは含む）。 */
    public static byte[] ciphertext(byte[] block) {
        requireOk(block);
        int length = block.length - SALT_BYTES - IV_BYTES;
        byte[] cipher = new byte[length];
        System.arraycopy(block, SALT_BYTES + IV_BYTES, cipher, 0, length);
        return cipher;
    }

    private static void requireOk(byte[] block) {
        int code = check(block);
        if (code != OK) {
            throw new IllegalArgumentException(BeeLayout.MESSAGE);
        }
    }
}

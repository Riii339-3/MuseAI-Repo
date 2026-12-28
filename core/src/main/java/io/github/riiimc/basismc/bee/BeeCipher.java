package io.github.riiimc.basismc.bee;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;
import java.util.Arrays;

/**
 * 暗号化ブロックの復号（Phase 5 の最小部分 / 仕様 §2）。
 *
 * <p>`[salt 16][IV 16][ciphertext]` を、UTF-8 のパスワードから
 * PBKDF2-HMAC-SHA1（10,000 回、256 bit）で作った鍵と AES-256-CBC/PKCS7 で開ける。
 *
 * <p>ブロックはファイル全体ではなく、{@link BeeLayout} で切り出した 1 ブロック分を渡すこと。
 * パディング有無の自動判別（NoPadding で開いて末尾の PKCS7 風バイトを剥がす処理）はしない。
 * 平文末尾が偶然その形でも壊れるうえ、切り出し位置の誤りを検出できなくなるためである。
 *
 * <p><b>パスワードは保持しない・ログに出さない。</b>失敗はコードで返し、例外は投げない。
 */
public final class BeeCipher {

    /** 鍵導出の反復回数（仕様 §2）。 */
    public static final int ITERATIONS = 10_000;
    /** 鍵長（bit）。 */
    public static final int KEY_BITS = 256;

    public static final int OK = 0;
    /** 外枠が壊れている（長さ・16 の倍数）。 */
    public static final int ERR_BLOCK = -1;
    /** 復号できない（パスワード違い・改竄・パディング不正）。 */
    public static final int ERR_DECRYPT = -2;
    /** パスワードが空。 */
    public static final int ERR_PASSWORD = -3;

    /** 復号の結果（失敗時 `plain` は空）。 */
    public static final class Result {
        private final int code;
        private final byte[] plain;

        private Result(int code, byte[] plain) {
            this.code = code;
            this.plain = plain;
        }

        public int code() {
            return code;
        }

        public boolean ok() {
            return code == OK;
        }

        public byte[] plain() {
            return plain.clone();
        }

        public String message() {
            return code == OK ? null : BeeLayout.MESSAGE;
        }
    }

    private BeeCipher() {
    }

    /** 暗号化ブロックを復号する。 */
    public static Result decrypt(byte[] block, String password) {
        if (BeeBlock.check(block) != BeeBlock.OK) {
            return new Result(ERR_BLOCK, new byte[0]);
        }
        if (password == null || password.isEmpty()) {
            return new Result(ERR_PASSWORD, new byte[0]);
        }
        byte[] key = null;
        try {
            key = derive(password, BeeBlock.salt(block));
            Cipher cipher = Cipher.getInstance("AES/CBC/PKCS5Padding");
            cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"),
                    new IvParameterSpec(BeeBlock.iv(block)));
            return new Result(OK, cipher.doFinal(BeeBlock.ciphertext(block)));
        } catch (GeneralSecurityException | RuntimeException e) {
            return new Result(ERR_DECRYPT, new byte[0]);
        } finally {
            if (key != null) {
                Arrays.fill(key, (byte) 0);
            }
        }
    }

    /** パスワードと salt から鍵を作る（呼び出し側で使い捨てる）。 */
    public static byte[] derive(String password, byte[] salt) throws GeneralSecurityException {
        char[] passwordChars = password.toCharArray();
        PBEKeySpec spec = new PBEKeySpec(passwordChars, salt, ITERATIONS, KEY_BITS);
        try {
            SecretKeyFactory factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA1");
            SecretKey key = factory.generateSecret(spec);
            return key.getEncoded();
        } finally {
            spec.clearPassword();
            Arrays.fill(passwordChars, '\0');
        }
    }

    /** 試験用: 平文から暗号化ブロックを作る（本番では使わない）。 */
    public static byte[] encryptForTest(byte[] plain, String password, byte[] salt, byte[] iv)
            throws GeneralSecurityException {
        byte[] key = derive(password, salt);
        Cipher cipher = Cipher.getInstance("AES/CBC/PKCS5Padding");
        cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"), new IvParameterSpec(iv));
        byte[] body = cipher.doFinal(plain);
        Arrays.fill(key, (byte) 0);
        byte[] block = new byte[BeeBlock.SALT_BYTES + BeeBlock.IV_BYTES + body.length];
        System.arraycopy(salt, 0, block, 0, BeeBlock.SALT_BYTES);
        System.arraycopy(iv, 0, block, BeeBlock.SALT_BYTES, BeeBlock.IV_BYTES);
        System.arraycopy(body, 0, block, BeeBlock.SALT_BYTES + BeeBlock.IV_BYTES, body.length);
        return block;
    }

    /** UTF-8 のつもりで書いた文字列のバイト列（ログ用ではなく検証用）。 */
    static byte[] utf8(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }
}

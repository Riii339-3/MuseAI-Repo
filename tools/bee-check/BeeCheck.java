import io.github.riiimc.basismc.bee.BeeBlock;
import io.github.riiimc.basismc.bee.BeeCipher;
import io.github.riiimc.basismc.bee.BeeConnector;
import io.github.riiimc.basismc.bee.Json;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * 実ファイル 1 本で「復号 → Connector 読み取り」を通す検査（CI 専用）。
 *
 * <p>パスワードは環境変数からのみ受け取り、**標準出力にも例外にも出さない**。
 * 使い方: `BeeCheck <file> <password-env-name>`。成功で終了コード 0。
 */
public final class BeeCheck {


    /**
     * 形の手掛かりを出す（秘密は出さない）。先頭 1 MiB を暗号文として、KDF と鍵長の候補を試し、
     * 平文らしさ（印字可能な ASCII の割合と `{` の有無）だけを報告する。
     */
    private static void probe(byte[] file, String password) {
        System.out.println("BEE 実ファイル試験: 先頭の分類=" + classify(file));
        int[] starts = {0, 4, 8, 16};
        int[][] kdfs = {{10000, 256}, {10000, 128}, {1000, 256}, {2048, 256}};
        String[] charsets = {"UTF-8", "UTF-16LE"};
        String best = "なし";
        int bestScore = -1;
        for (String charset : charsets) {
            for (int[] kdf : kdfs) {
                for (int s : starts) {
                    int from = s + 32;
                    int length = Math.min(1 << 20, file.length - from) / 16 * 16;
                    if (length < 512) {
                        continue;
                    }
                    int score = scoreOf(file, from, length, kdf[0], kdf[1], charset, password);
                    if (score > bestScore) {
                        bestScore = score;
                        best = charset + ", 反復=" + kdf[0] + ", 鍵=" + kdf[1] + ", 先頭=" + s
                                + ", 印字率=" + score + "%";
                    }
                }
            }
        }
        System.out.println("BEE 実ファイル試験: 手掛かり=" + best);
    }

    private static String classify(byte[] file) {
        if (file.length > 4 && file[0] == 'P' && file[1] == 'K') {
            return "ZIP";
        }
        if (file.length > 2 && (file[0] & 0xFF) == 0x1F && (file[1] & 0xFF) == 0x8B) {
            return "GZIP";
        }
        if (file.length > 4 && file[0] == '{') {
            return "JSON（暗号化されていない）";
        }
        return "不明（バイナリ）";
    }

    private static int scoreOf(byte[] file, int from, int length, int iterations, int keyBits,
            String charset, String password) {
        try {
            byte[] salt = java.util.Arrays.copyOfRange(file, from - 32, from - 16);
            byte[] iv = java.util.Arrays.copyOfRange(file, from - 16, from);
            javax.crypto.spec.PBEKeySpec spec = new javax.crypto.spec.PBEKeySpec(
                    password.toCharArray(), salt, iterations, keyBits);
            byte[] key = javax.crypto.SecretKeyFactory.getInstance("PBKDF2WithHmacSHA1")
                    .generateSecret(spec).getEncoded();
            javax.crypto.Cipher cipher = javax.crypto.Cipher.getInstance("AES/CBC/NoPadding");
            cipher.init(javax.crypto.Cipher.DECRYPT_MODE,
                    new javax.crypto.spec.SecretKeySpec(key, "AES"),
                    new javax.crypto.spec.IvParameterSpec(iv));
            byte[] plain = cipher.doFinal(java.util.Arrays.copyOfRange(file, from, from + length));
            int printable = 0;
            for (byte b : plain) {
                int c = b & 0xFF;
                if ((c >= 0x20 && c < 0x7F) || c == '\n' || c == '\r' || c == '\t') {
                    printable++;
                }
            }
            return printable * 100 / plain.length;
        } catch (Throwable error) {
            return -1;
        }
    }

    private static int indexOf(byte[] haystack, byte[] needle) {
        outer:
        for (int i = 0; i + needle.length <= haystack.length; i++) {
            for (int j = 0; j < needle.length; j++) {
                if (haystack[i + j] != needle[j]) {
                    continue outer;
                }
            }
            return i;
        }
        return -1;
    }

    /** `{` から始まるオブジェクトの終わり（文字列とエスケープを考慮）。 */
    private static int matchBrace(byte[] bytes, int start) {
        int depth = 0;
        boolean inString = false;
        for (int i = start; i < bytes.length; i++) {
            byte c = bytes[i];
            if (inString) {
                if (c == '\\') {
                    i++;
                } else if (c == '"') {
                    inString = false;
                }
                continue;
            }
            if (c == '"') {
                inString = true;
            } else if (c == '{') {
                depth++;
            } else if (c == '}') {
                if (--depth == 0) {
                    return i;
                }
            }
        }
        return -1;
    }

    public static void main(String[] args) throws Exception {
        if (args.length < 2) {
            System.out.println("使い方: BeeCheck <file> <password-env-name>");
            System.exit(2);
        }
        Path path = Path.of(args[0]);
        String password = System.getenv(args[1]);
        if (password == null || password.isEmpty()) {
            System.out.println("BEE 実ファイル試験: NG（パスワードが空）");
            System.exit(1);
        }
        byte[] file = Files.readAllBytes(path);
        probe(file, password);

        System.out.println("BEE 実ファイル試験: 読み込み " + file.length + " バイト");

        // 実ファイルは「ヘッダ + 暗号化ブロック + 末尾の付加データ」の形があり得るので、
        // 先頭の数バイトと末尾の数バイトをずらしながら復号を試す（成功した組み合わせを記録する）。
        int[] starts = {0, 4, 8, 16, 24, 32};
        int[] trims = {0, 16, 32, 48, 64, 80, 96};
        BeeCipher.Result opened = null;
        int usedStart = -1;
        int usedTrim = -1;
        int attempts = 0;
        for (int trim : trims) {
            for (int s : starts) {
                int available = file.length - s - trim;
                int aligned = available / 16 * 16;
                if (aligned < 48) {
                    continue;
                }
                byte[] block = java.util.Arrays.copyOfRange(file, s, s + aligned);
                attempts++;
                BeeCipher.Result result = BeeCipher.decrypt(block, password);
                if (result.ok()) {
                    opened = result;
                    usedStart = s;
                    usedTrim = trim;
                    break;
                }
            }
            if (opened != null) {
                break;
            }
        }
        if (opened == null) {
            System.out.println("BEE 実ファイル試験: NG（復号できません／試行 " + attempts + " 回）");
            System.exit(1);
        }
        System.out.println("BEE 実ファイル試験: 復号 OK（先頭=" + usedStart + " バイト, 末尾=" + usedTrim
                + " バイトを除く, 試行 " + attempts + " 回）");
        byte[] plain = opened.plain();
        System.out.println("BEE 実ファイル試験: 平文=" + plain.length + " バイト");

        // 平文が大きい場合は Connector（`{"Value":` で始まる最初のオブジェクト）だけを取り出す。
        byte[] connectorBytes = plain;
        Json.Result json = Json.parse(plain);
        if (!json.ok()) {
            int start = indexOf(plain, "{\"Value\"".getBytes(java.nio.charset.StandardCharsets.UTF_8));
            if (start >= 0) {
                int end = matchBrace(plain, start);
                if (end > start) {
                    connectorBytes = java.util.Arrays.copyOfRange(plain, start, end + 1);
                    json = Json.parse(connectorBytes);
                    System.out.println("BEE 実ファイル試験: Connector 部分を切り出しました（"
                            + connectorBytes.length + " バイト）");
                }
            }
        }
        System.out.println("BEE 実ファイル試験: JSON " + (json.ok() ? "OK" : "NG code=" + json.code()));

        BeeConnector.Result connector = BeeConnector.read(connectorBytes);
        if (!connector.ok()) {
            System.out.println("BEE 実ファイル試験: Connector NG（code=" + connector.code() + "）");
            System.exit(1);
        }
        System.out.println("BEE 実ファイル試験: Connector OK（版=" + connector.uniqueVersion()
                + ", Section=" + connector.sections().size() + "）");
        for (BeeConnector.Section section : connector.sections()) {
            System.out.println("  - platform=" + section.platform() + ", mode=" + section.assetMode()
                    + ", endByte=" + section.endByte() + ", format=" + section.formatVersion());
        }
        if (connector.meta() != null) {
            System.out.println("  MetaData: 骨=" + connector.meta().bonesCount()
                    + ", 種類=" + connector.meta().contentKind()
                    + ", 三角=" + connector.meta().trianglesCount()
                    + ", 材質=" + connector.meta().materialCount());
        }
        System.out.println("BEE 実ファイル試験: OK（パスワードは表示も保存もしない）");
    }
}

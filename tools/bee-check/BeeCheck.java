import io.github.riiimc.basismc.bee.BeeCipher;
import io.github.riiimc.basismc.bee.BeeConnector;
import io.github.riiimc.basismc.bee.BeeLayout;
import io.github.riiimc.basismc.bee.Json;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/**
 * 実 BEE 1 本の CI 検査（{@code docs/policy/secret-handling.md}）。
 *
 * <p><b>取り扱いの規則</b>（利用者の指示, 2026-12-29）:
 * <ul>
 *   <li>検体はメモリ上でだけ扱う。ディスク・キャッシュ・artifact へ保存しない。</li>
 *   <li>URL とパスワードは環境変数からのみ読む。標準出力・例外メッセージには出さない。</li>
 *   <li>出力は <b>OK / NG と結果コードだけ</b>。ファイル由来の値（版・プラットフォーム名・サイズ等）は出さない。
 *       公開リポジトリのログは誰でも閲覧できるため、「記録」とみなす。</li>
 * </ul>
 *
 * <p>検査内容: ヘッダ → Connector ブロックの復号（PKCS7、ブロック単位）→ Connector の読み取り →
 * 各 Section を {@code EndByte} の範囲で切り出し、それぞれ復号できるか（PKCS7）を確かめて捨てる。
 *
 * <p>使い方: {@code BeeCheck <URL 環境変数名> <パスワード環境変数名>}。成功で終了コード 0。
 */
public final class BeeCheck {

    /** 検体の上限（メモリ上に載せるため）。 */
    private static final long MAX_DOWNLOAD_BYTES = 1L << 30;

    public static void main(String[] args) {
        int code;
        try {
            code = run(args);
        } catch (Throwable t) {
            // 例外の内容は出さない（URL・パスワード・ファイル由来の値が混ざり得る）。
            System.out.println("BEE 実ファイル試験: NG（例外: " + t.getClass().getSimpleName() + "）");
            code = 1;
        }
        System.exit(code);
    }

    private static int run(String[] args) throws Exception {
        if (args.length < 2) {
            System.out.println("BEE 実ファイル試験: NG（引数が不足）");
            return 2;
        }
        String url = System.getenv(args[0]);
        String password = System.getenv(args[1]);
        if (url == null || url.isEmpty() || password == null || password.isEmpty()) {
            System.out.println("BEE 実ファイル試験: 未実行（シークレットが未設定）");
            return 3;
        }
        URI uri = URI.create(url);
        if (!"https".equalsIgnoreCase(uri.getScheme())) {
            System.out.println("BEE 実ファイル試験: NG（URL は https のみ）");
            return 1;
        }

        byte[] file = download(uri);
        String verdict;
        try {
            verdict = verify(file, password);
        } finally {
            Arrays.fill(file, (byte) 0);
        }
        System.out.println(verdict == null
                ? "BEE 実ファイル試験: OK"
                : "BEE 実ファイル試験: NG（" + verdict + "）");
        return verdict == null ? 0 : 1;
    }

    /** メモリへ取得する。ファイルへは書かない。 */
    private static byte[] download(URI uri) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) uri.toURL().openConnection();
        conn.setConnectTimeout(30_000);
        conn.setReadTimeout(120_000);
        conn.setRequestProperty("Accept-Encoding", "identity");
        try (InputStream in = conn.getInputStream()) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[1 << 16];
            long total = 0;
            int read;
            while ((read = in.read(buffer)) != -1) {
                total += read;
                if (total > MAX_DOWNLOAD_BYTES) {
                    throw new IllegalStateException("検体が上限を超えました");
                }
                out.write(buffer, 0, read);
            }
            Arrays.fill(buffer, (byte) 0);
            return out.toByteArray();
        } finally {
            conn.disconnect();
        }
    }

    /** 検査本体。成功なら null、失敗なら結果コードだけを返す。 */
    static String verify(byte[] file, String password) {
        if (file.length < BeeLayout.REMOTE_HEADER_BYTES) {
            return "ヘッダ不足";
        }
        long connectorLength = BeeLayout.remoteConnectorLength(file);
        if (connectorLength <= 0 || connectorLength > BeeLayout.MAX_CONNECTOR_BYTES
                || connectorLength > file.length - BeeLayout.REMOTE_HEADER_BYTES) {
            return "Connector 長が不正";
        }
        int connectorEnd = BeeLayout.REMOTE_HEADER_BYTES + (int) connectorLength;
        byte[] connectorBlock = Arrays.copyOfRange(file, BeeLayout.REMOTE_HEADER_BYTES, connectorEnd);

        BeeCipher.Result connector = BeeCipher.decrypt(connectorBlock, password);
        if (!connector.ok()) {
            return "Connector の復号 code=" + connector.code();
        }
        byte[] json = connector.plain();
        Arrays.fill(connectorBlock, (byte) 0);

        byte[] connectorJson = connectorJson(json);
        Arrays.fill(json, (byte) 0);
        if (connectorJson == null) {
            return "Connector の JSON が読めない";
        }
        BeeConnector.Result meta = BeeConnector.read(connectorJson);
        Arrays.fill(connectorJson, (byte) 0);
        if (!meta.ok()) {
            return "Connector の読み取り code=" + meta.code();
        }

        // 各 Section の範囲を計算し（EndByte = 暗号化後の長さ）、それぞれ復号できるか確かめる。
        int count = meta.sections().size();
        int[] endBytes = new int[count];
        for (int i = 0; i < count; i++) {
            long length = meta.sections().get(i).endByte();
            if (length <= 0 || length > Integer.MAX_VALUE) {
                return "Section 長が不正";
            }
            endBytes[i] = (int) length;
        }
        BeeLayout.Result layout = BeeLayout.readRemote(Arrays.copyOf(file, BeeLayout.REMOTE_HEADER_BYTES),
                file.length, endBytes);
        if (!layout.ok()) {
            return "Section の範囲 code=" + layout.code();
        }
        for (BeeLayout.Range range : layout.sections()) {
            byte[] block = Arrays.copyOfRange(file, (int) range.start(), (int) range.end() + 1);
            BeeCipher.Result section = BeeCipher.decrypt(block, password);
            Arrays.fill(block, (byte) 0);
            if (!section.ok()) {
                return "Section の復号 code=" + section.code();
            }
            Arrays.fill(section.plain(), (byte) 0);
        }
        return null;
    }

    /**
     * Connector の JSON を取り出す。巨大な埋め込みで全体が読めない場合は、必要な項目
     * （UniqueVersion / BasisBundleGenerated / MetaData）だけを組み直す。
     */
    private static byte[] connectorJson(byte[] plain) {
        if (Json.parse(plain).ok()) {
            return plain;
        }
        String text = new String(plain, StandardCharsets.UTF_8);
        String bundle = valueAfter(text, "\"BasisBundleGenerated\"");
        if (bundle == null) {
            return null;
        }
        String version = quotedAfter(text, "\"UniqueVersion\"");
        String meta = valueAfter(text, "\"MetaData\"");
        StringBuilder builder = new StringBuilder("{\"Value\":{");
        if (version != null) {
            builder.append("\"UniqueVersion\":\"").append(version).append("\",");
        }
        builder.append("\"BasisBundleGenerated\":").append(bundle);
        if (meta != null) {
            builder.append(",\"MetaData\":").append(meta);
        }
        builder.append("}}");
        byte[] rebuilt = builder.toString().getBytes(StandardCharsets.UTF_8);
        return Json.parse(rebuilt).ok() ? rebuilt : null;
    }

    private static String quotedAfter(String text, String key) {
        int at = text.indexOf(key);
        if (at < 0) {
            return null;
        }
        int colon = text.indexOf(':', at + key.length());
        if (colon < 0) {
            return null;
        }
        int open = text.indexOf('"', colon + 1);
        int close = open < 0 ? -1 : text.indexOf('"', open + 1);
        return close < 0 ? null : text.substring(open + 1, close);
    }

    /** キーの直後の配列またはオブジェクトを、対応する括弧まで取り出す。 */
    private static String valueAfter(String text, String key) {
        int at = text.indexOf(key);
        if (at < 0) {
            return null;
        }
        int colon = text.indexOf(':', at + key.length());
        if (colon < 0) {
            return null;
        }
        int bracket = text.indexOf('[', colon);
        int brace = text.indexOf('{', colon);
        char open;
        int start;
        if (bracket >= 0 && (brace < 0 || bracket < brace)) {
            open = '[';
            start = bracket;
        } else if (brace >= 0) {
            open = '{';
            start = brace;
        } else {
            return null;
        }
        char close = open == '[' ? ']' : '}';
        int depth = 0;
        boolean inString = false;
        for (int i = start; i < text.length(); i++) {
            char c = text.charAt(i);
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
            } else if (c == open) {
                depth++;
            } else if (c == close && --depth == 0) {
                return text.substring(start, i + 1);
            }
        }
        return null;
    }
}

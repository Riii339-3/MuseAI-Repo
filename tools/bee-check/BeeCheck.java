import io.github.riiimc.basismc.bee.BeeCipher;
import io.github.riiimc.basismc.bee.BeeConnector;
import io.github.riiimc.basismc.bee.BeeLayout;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;

/**
 * 実ファイル 1 本で「ヘッダ → Connector 復号 → Section 範囲の確定」を通す検査（CI 専用）。
 *
 * <p>BEE はブロックごとに独立に暗号化されているため、ファイル全体を 1 本の CBC
 * ストリームとして復号することはしない。先頭 8 バイトの Connector 長に従い、
 * Connector ブロックだけを読んで復号する。Section の中身は読まない
 * （`docs/policy/secret-handling.md` §4）。
 *
 * <p>パスワードは環境変数からのみ受け取り、標準出力にも例外にも出さない。
 * 使い方: `BeeCheck <file> <password-env-name>`。成功で終了コード 0。
 */
public final class BeeCheck {

    private static void ng(String reason) {
        System.out.println("BEE 実ファイル試験: NG（" + reason + "）");
        System.exit(1);
    }

    public static void main(String[] args) throws Exception {
        if (args.length < 2) {
            System.out.println("使い方: BeeCheck <file> <password-env-name>");
            System.exit(2);
        }
        Path path = Path.of(args[0]);
        String password = System.getenv(args[1]);
        if (password == null || password.isEmpty()) {
            ng("パスワードが空");
        }
        long fileSize = Files.size(path);
        if (fileSize < BeeLayout.REMOTE_HEADER_BYTES) {
            ng("ファイルが短すぎます");
        }

        byte[] header;
        byte[] connectorBlock;
        try (InputStream in = Files.newInputStream(path)) {
            header = in.readNBytes(BeeLayout.REMOTE_HEADER_BYTES);
            if (header.length != BeeLayout.REMOTE_HEADER_BYTES) {
                ng("ヘッダを読めません");
            }
            long connectorLength = BeeLayout.remoteConnectorLength(header);
            if (connectorLength <= 0 || connectorLength > BeeLayout.MAX_CONNECTOR_BYTES
                    || connectorLength > fileSize - BeeLayout.REMOTE_HEADER_BYTES) {
                ng("Connector 長が不正");
            }
            connectorBlock = in.readNBytes((int) connectorLength);
            if (connectorBlock.length != connectorLength) {
                ng("Connector を読み切れません");
            }
        }

        System.out.println("BEE 実ファイル試験: 読み込み " + fileSize + " バイト");

        BeeCipher.Result cipher = BeeCipher.decrypt(connectorBlock, password);
        Arrays.fill(connectorBlock, (byte) 0);
        if (!cipher.ok()) {
            ng("Connector を復号できません");
        }
        byte[] plain = cipher.plain();
        BeeConnector.Result connector = BeeConnector.read(plain);
        Arrays.fill(plain, (byte) 0);
        if (!connector.ok()) {
            ng("Connector を読めません");
        }
        if (connector.sections().isEmpty()) {
            ng("Section がありません");
        }

        long[] endBytes = new long[connector.sections().size()];
        for (int i = 0; i < endBytes.length; i++) {
            endBytes[i] = connector.sections().get(i).endByte();
        }
        BeeLayout.Result layout = BeeLayout.readRemote(header, fileSize, endBytes);
        if (!layout.ok()) {
            ng("Section の範囲が不正");
        }

        System.out.println("BEE 実ファイル試験: Connector OK（版=" + connector.uniqueVersion()
                + ", Section=" + connector.sections().size() + "）");
        for (int i = 0; i < connector.sections().size(); i++) {
            BeeConnector.Section section = connector.sections().get(i);
            BeeLayout.Range range = layout.sections()[i];
            System.out.println("  - platform=" + section.platform() + ", mode=" + section.assetMode()
                    + ", endByte=" + section.endByte() + ", format=" + section.formatVersion()
                    + ", assetBundleEndByte=" + section.assetBundleEndByte()
                    + ", range=" + range.start() + "-" + range.end());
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

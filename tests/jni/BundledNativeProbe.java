import io.github.riiimc.basismc.nativebridge.NativeBridge;

/**
 * jar に同梱したネイティブライブラリを、jar から取り出して実際にロードする確認用プログラム。
 *
 * <p>CI（`.github/workflows/native.yml` の `jar-bundle` ジョブ）から
 * {@code java -cp <core の jar> tests/jni/BundledNativeProbe.java} として実行する。
 *
 * <p>単体テストではクラスパスが jar ではなくディレクトリになるため、
 * 「jar に入れたものが読めるか」はここでしか確認できない。
 */
public final class BundledNativeProbe {

    public static void main(String[] args) {
        System.out.println("platform: " + NativeBridge.platformKey());
        System.out.println("resource: " + "basismc/native/" + NativeBridge.platformKey());
        if (!NativeBridge.hasBundled()) {
            System.out.println("同梱されたネイティブライブラリが見つかりません");
            System.exit(1);
        }
        if (!NativeBridge.tryLoad()) {
            System.out.println(NativeBridge.statusMessage());
            System.exit(2);
        }
        int abi = NativeBridge.bmcAbiVersion();
        System.out.println("ABI=" + abi);
        if (abi != NativeBridge.EXPECTED_ABI_VERSION) {
            System.out.println("ABI バージョン不一致（期待 " + NativeBridge.EXPECTED_ABI_VERSION + "）");
            System.exit(3);
        }
        System.out.println("OK: jar 同梱のネイティブライブラリを読み込みました");
    }

    private BundledNativeProbe() {
    }
}

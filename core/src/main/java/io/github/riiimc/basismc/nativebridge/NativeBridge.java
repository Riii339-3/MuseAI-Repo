package io.github.riiimc.basismc.nativebridge;

/**
 * Native（Rust）との境界。
 *
 * <p>設計方針（{@code docs/architecture/02-jni.md}）:
 * <ul>
 *   <li>C ABI を境界にし、JNI は「呼び出しの入口」だけに使う。</li>
 *   <li>毎フレーム JNI を叩かない。重い処理は Native 側でバッチ化する（今後）。</li>
 *   <li>Native のエラーは<b>コード</b>で受け取り、文言は Java 側で決める
 *       （Native から自由文を受け取らない）。</li>
 * </ul>
 *
 * <p>Phase 1 では ABI バージョンの往復だけを実装する。ここが通らないと以降が成立しない。
 */
public final class NativeBridge {

    /** Java 側が期待する ABI バージョン。Native 側と一致しなければロードしない。 */
    public static final int EXPECTED_ABI_VERSION = 1;

    /** ライブラリの場所を明示するための環境変数（未設定なら {@code bmc_jni} を名前で探す）。 */
    public static final String LIB_PATH_ENV = "BASISMC_NATIVE_LIB";

    private static volatile boolean loaded;
    private static volatile String loadFailure;

    private NativeBridge() {
    }

    /**
     * ネイティブライブラリを読み込む。何度呼んでも 1 回しか試行しない。
     *
     * @return 読み込めたら {@code true}
     */
    public static synchronized boolean tryLoad() {
        if (loaded) {
            return true;
        }
        if (loadFailure != null) {
            return false;
        }
        try {
            String explicit = System.getenv(LIB_PATH_ENV);
            if (explicit != null && !explicit.isBlank()) {
                System.load(explicit);
            } else {
                System.loadLibrary("bmc_jni");
            }
            int version = bmcAbiVersion();
            if (version != EXPECTED_ABI_VERSION) {
                // 不一致は「読み込めたが使えない」なので失敗として扱う
                loadFailure = "ABI バージョン不一致（native=" + version + ", java=" + EXPECTED_ABI_VERSION + "）";
                return false;
            }
            loaded = true;
            return true;
        } catch (UnsatisfiedLinkError | SecurityException e) {
            // 例外そのものはパスを含むことがあるため、外へは出さない
            loadFailure = e.getClass().getSimpleName();
            return false;
        }
    }

    public static boolean isLoaded() {
        return loaded;
    }

    /**
     * 読み込みに失敗した理由。**外部（UI・ログ）へ出す場合は {@link #statusMessage()} を使う。**
     */
    public static String loadFailure() {
        return loadFailure;
    }

    /** ユーザーへ見せてよい状態の説明。パスや例外の詳細は含めない。 */
    public static String statusMessage() {
        if (loaded) {
            return "Native ライブラリを読み込みました（ABI " + EXPECTED_ABI_VERSION + "）。";
        }
        if (loadFailure == null) {
            return "Native ライブラリはまだ読み込んでいません。";
        }
        return "Native ライブラリを読み込めませんでした（" + loadFailure + "）。";
    }

    /** Native 側の ABI バージョン。{@link #tryLoad()} 成功後にのみ呼ぶこと。 */
    public static native int bmcAbiVersion();
}

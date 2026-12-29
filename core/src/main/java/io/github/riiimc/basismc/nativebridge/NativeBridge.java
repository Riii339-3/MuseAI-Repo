package io.github.riiimc.basismc.nativebridge;

/**
 * Native（Rust）との境界。
 *
 * <p>設計方針（{@code docs/architecture/02-java-native-bridge.md}）:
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

    /** ライブラリの場所を明示するための環境変数（最優先）。 */
    public static final String LIB_PATH_ENV = "BASISMC_NATIVE_LIB";

    /** jar 内に同梱するネイティブライブラリの場所。 */
    private static final String BUNDLED_ROOT = "basismc/native";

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
            // 優先順位: 環境変数（開発用） > jar 同梱（配布物） > 名前で探す（フォールバック）
            String explicit = System.getenv(LIB_PATH_ENV);
            if (explicit != null && !explicit.isBlank()) {
                System.load(explicit);
            } else if (hasBundled()) {
                System.load(extractBundledToTemp());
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
        } catch (UnsatisfiedLinkError | SecurityException | java.io.IOException e) {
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

    /** 現在の OS / CPU に対応するキー（例: {@code linux-x86_64}）。 */
    public static String platformKey() {
        return platformKey(System.getProperty("os.name", ""), System.getProperty("os.arch", ""));
    }

    /**
     * OS 名と CPU 名からキーを作る。
     *
     * <p>jar 内のパス（{@code basismc/native/<key>/}）と一致させるため、
     * 値は {@code build.gradle} のマッピングと揃えてある（テストで検査する）。
     */
    static String platformKey(String osName, String osArch) {
        String os = osName.toLowerCase(java.util.Locale.ROOT);
        String arch = osArch.toLowerCase(java.util.Locale.ROOT);
        String osKey;
        if (os.contains("linux")) {
            osKey = "linux";
        } else if (os.contains("mac") || os.contains("darwin")) {
            // "darwin" は "win" を含むため、Windows 判定より先に macOS を判定する
            osKey = "macos";
        } else if (os.contains("windows")) {
            osKey = "windows";
        } else {
            osKey = "unknown";
        }
        String archKey;
        if (arch.equals("amd64") || arch.equals("x86_64")) {
            archKey = "x86_64";
        } else if (arch.equals("aarch64") || arch.equals("arm64")) {
            archKey = "aarch64";
        } else {
            archKey = "unknown";
        }
        return osKey + "-" + archKey;
    }

    /** ネイティブライブラリのファイル名（OS ごとの拡張子）。 */
    static String libraryFileName() {
        String key = platformKey();
        if (key.startsWith("windows")) {
            return "bmc_jni.dll";
        }
        if (key.startsWith("macos")) {
            return "libbmc_jni.dylib";
        }
        return "libbmc_jni.so";
    }

    static String resourcePath() {
        return BUNDLED_ROOT + "/" + platformKey() + "/" + libraryFileName();
    }

    /** jar に現在のプラットフォーム向けのネイティブライブラリが入っているか。 */
    public static boolean hasBundled() {
        return NativeBridge.class.getClassLoader().getResource(resourcePath()) != null;
    }

    private static String extractBundledToTemp() throws java.io.IOException {
        String name = libraryFileName();
        String suffix = name.substring(name.lastIndexOf('.'));
        java.nio.file.Path temp = java.nio.file.Files.createTempFile("basismc-native-", suffix);
        temp.toFile().deleteOnExit();
        try (java.io.InputStream in = NativeBridge.class.getClassLoader().getResourceAsStream(resourcePath())) {
            if (in == null) {
                throw new java.io.IOException("bundled native library is missing");
            }
            java.nio.file.Files.copy(in, temp, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        }
        // 一時ファイルは所有者だけが実行できるようにする
        temp.toFile().setExecutable(true, true);
        return temp.toAbsolutePath().toString();
    }

    /** Native 側の ABI バージョン。{@link #tryLoad()} 成功後にのみ呼ぶこと。 */
    public static native int bmcAbiVersion();

    private static final java.util.concurrent.atomic.AtomicLong JNI_CALLS =
            new java.util.concurrent.atomic.AtomicLong();

    /** ここまでにネイティブへ入った回数（§7 の呼び出し回数の実測用）。 */
    public static long jniCalls() {
        return JNI_CALLS.get();
    }

    /** カウンタを 0 に戻す。 */
    public static void resetJniCalls() {
        JNI_CALLS.set(0L);
    }

    /** ネイティブへ入る直前に数える。 */
    static void countJniCall() {
        JNI_CALLS.incrementAndGet();
    }

    /** ネイティブをバイト順そのままで読む（ダイレクトバッファの既定はビッグエンディアン）。 */
    static java.nio.ByteBuffer direct(long pointer, int floats) {
        countJniCall();
        java.nio.ByteBuffer buffer = bmcAnimDirectBuffer(pointer, floats);
        return buffer == null ? null : buffer.order(java.nio.ByteOrder.nativeOrder());
    }

    // ---- アニメーション（IK・揺れ）用のバッファ（U-17 / P2-5）----
    //
    // JNI のスカラー引数だけを使う。配列（jfloatArray）は JNI 関数テーブルが要るため、
    // いまは「Native 側に確保した f32 バッファの実アドレス（long）」をやり取りする。
    // 一括転送（ByteBuffer）は次の段階。詳細は NativeBridge の利用側（AnimBridge）を見ること。

    static native long bmcAnimBufferNew(int floats);

    static native void bmcAnimBufferFree(long pointer, int floats);

    static native int bmcAnimBufferSet(long pointer, int floats, int index, float value);

    /**
     * バッファをダイレクト {@link java.nio.ByteBuffer} として受け取る（U-17 / P2-5 の一括転送）。
     *
     * <p>以後は {@code putFloat}/{@code getFloat} で書く・読む。1 要素ごとに JNI を叩かないので、
     * 求解あたりの呼び出し回数が 1 桁に収まる。**バッファより長く生かしてはならない。**
     */
    static native java.nio.ByteBuffer bmcAnimDirectBuffer(long pointer, int floats);

    static native float bmcAnimBufferGet(long pointer, int floats, int index);

    static native int bmcAnimLegSolve(long input, int inputFloats, long output, int outputFloats);

    // ---- 揺れ（U-17 / P2-5）: 状態を Native 側に持つセッション方式 ----

    static native long bmcAnimSessionNew();

    static native int bmcAnimSessionFree(long handle);

    static native long bmcAnimSessionBuffer(long handle, int which);

    static native int bmcAnimSessionBufferLength(long handle, int which);

    static native int bmcAnimJiggleReserve(long handle, int points, int colliders);

    static native int bmcAnimJiggleBind(long handle);

    static native int bmcAnimJiggleStep(long handle);

    // ---- 脊椎（U-17 / P2-5）----

    static native int bmcAnimSpineReserve(long handle, int bones);

    static native int bmcAnimSpineBind(long handle);

    static native int bmcAnimSpineSolve(long handle);

    // ---- 腕（U-17 / P2-5）----

    static native int bmcAnimArmNew(long handle, int isLeft);

    static native int bmcAnimArmSolve(long handle);

    // ---- フレーム計画（U-17 / P2-5）----

    static native int bmcAnimPlanNew(long handle);

    static native int bmcAnimPlanBind(long handle);

    static native int bmcAnimPlanFrame(long handle);

    // ---- 体格フィット（U-17 / P2-5）----

    static native int bmcAnimFitNew(long handle);

    static native int bmcAnimFitBody(long handle);

    static native int bmcAnimFitSlack(long handle);

    static native int bmcAnimFitScale(long handle);
}

//? if <26.1 {
package io.github.riiimc.basismc.client;

import io.github.riiimc.basismc.avatar.AvatarLoader;
import io.github.riiimc.basismc.avatar.AvatarSource;
import io.github.riiimc.basismc.avatar.RenderMesh;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 表示中のアバター（描画用メッシュ）の持ち主（要件 3.10〜3.12）。
 *
 * <p>読み込み（取得・GLB 解析・変換）は<b>単一の背景スレッド</b>で行う。描画スレッドは
 * {@link #mesh()} で volatile な参照を読むだけで、待たない。後から来た要求が勝つ（世代番号で古い結果を捨てる）。
 * 失敗しても例外は出さず、状態と理由コードを残す（表示はバニラの形へ戻る）。
 * 値（パス・URL）はログへ出さない。
 */
@Environment(EnvType.CLIENT)
public final class AvatarRuntime {

    public enum State { NONE, LOADING, READY, FAILED }

    private static final Logger LOGGER = LoggerFactory.getLogger("basismc");
    private static final String SELF_TEST_RESOURCE = "/assets/basismc/selftest/triangle.glb";
    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "basismc-avatar-load");
        thread.setDaemon(true);
        return thread;
    });
    private static final Object LOCK = new Object();

    // 書き込みは LOCK の中だけ。読み取りは volatile で待たない。
    private static long generation;
    private static volatile RenderMesh mesh;
    private static volatile State state = State.NONE;
    private static volatile int failCode;

    private AvatarRuntime() {
    }

    /** 表示すべきメッシュ（READY のときだけ非 null）。描画スレッドから毎フレーム呼んでよい。 */
    public static RenderMesh mesh() {
        return mesh;
    }

    public static State state() {
        return state;
    }

    /** FAILED のときの理由コード（`AvatarLoader` / `RenderMesh` の値）。それ以外は 0。 */
    public static int failCode() {
        return failCode;
    }

    /** 読み込みを要求する。即座に戻る。`source` が null なら解除（バニラの形へ戻る）。 */
    public static void request(AvatarSource source) {
        long gen;
        synchronized (LOCK) {
            gen = ++generation;
            mesh = null;
            failCode = 0;
            state = source == null ? State.NONE : State.LOADING;
        }
        if (source != null) {
            WORKER.execute(() -> load(gen, source));
        }
    }

    /** 解除（`request(null)` と同じ）。 */
    public static void clear() {
        request(null);
    }

    private static void load(long gen, AvatarSource source) {
        int code;
        RenderMesh result = null;
        int vertices = 0;
        try {
            AvatarLoader.Fetched fetched = AvatarLoader.fetch(source);
            code = fetched.code();
            if (fetched.ok()) {
                AvatarLoader.Loaded loaded = AvatarLoader.load(fetched.bytes());
                code = loaded.code();
                if (loaded.ok()) {
                    RenderMesh.Result converted = RenderMesh.fromPrimitive(
                            AvatarLoader.firstPrimitive(loaded.model()));
                    code = converted.code();
                    result = converted.mesh();
                }
            }
        } catch (Throwable error) {
            code = AvatarLoader.ERR_IO;
        }
        synchronized (LOCK) {
            if (gen != generation) {
                return; // 後の要求が来ているので捨てる
            }
            if (result != null) {
                mesh = result;
                state = State.READY;
                vertices = result.vertexCount();
            } else {
                state = State.FAILED;
                failCode = code;
            }
        }
        if (result != null) {
            LOGGER.info("BasisMC アバターを読み込みました（頂点={}）", vertices);
        } else {
            LOGGER.warn("BasisMC アバターを読み込めませんでした（コード={}）", code);
        }
    }

    /**
     * 起動試験（ログで合否を出す）。同梱の三角形 GLB を、実際の取得経路（ファイル）で読めるかを確かめる。
     * 表示は差し替えない（利用者のアバターを上書きしない）。
     */
    public static void selfTest() {
        WORKER.execute(() -> {
            Path temp = null;
            try {
                try (InputStream in = AvatarRuntime.class.getResourceAsStream(SELF_TEST_RESOURCE)) {
                    if (in == null) {
                        throw new IOException("resource");
                    }
                    temp = Files.createTempFile("basismc-selftest", ".glb");
                    Files.copy(in, temp, StandardCopyOption.REPLACE_EXISTING);
                }
                AvatarSource.Result parsed = AvatarSource.parse(temp.toString());
                if (!parsed.ok()) {
                    LOGGER.error("BasisMC アバター読込の自己診断: NG（場所の検査 コード={}）", parsed.code());
                    return;
                }
                AvatarLoader.Fetched fetched = AvatarLoader.fetch(parsed.source());
                AvatarLoader.Loaded loaded = fetched.ok() ? AvatarLoader.load(fetched.bytes()) : null;
                RenderMesh.Result converted = loaded != null && loaded.ok()
                        ? RenderMesh.fromPrimitive(AvatarLoader.firstPrimitive(loaded.model()))
                        : null;
                if (converted != null && converted.ok()) {
                    LOGGER.info("BasisMC アバター読込の自己診断: OK（頂点={}, 三角形={}）",
                            converted.mesh().vertexCount(), converted.mesh().triangleCount());
                } else {
                    LOGGER.error("BasisMC アバター読込の自己診断: NG（取得={}, 読取={}, 変換={}）",
                            fetched.code(), loaded == null ? "-" : loaded.code(),
                            converted == null ? "-" : converted.code());
                }
            } catch (Throwable error) {
                LOGGER.error("BasisMC アバター読込の自己診断に失敗しました: {}", error.getClass().getName());
            } finally {
                if (temp != null) {
                    try {
                        Files.deleteIfExists(temp);
                    } catch (IOException ignored) {
                        // 一時ファイルの掃除失敗で起動を止めない
                    }
                }
            }
        });
    }
}
//?}

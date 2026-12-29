package io.github.riiimc.basismc.avatar;

import io.github.riiimc.basismc.avatar.GlbModel.Primitive;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.OptionalLong;

/**
 * アバターの GLB を、絶対パスまたは https の raw リンクから取得して読む（Phase 3 / 要件 3.10）。
 *
 * <p>Minecraft に依存しない。呼び出し側（クライアント）は、このクラスを<b>バックグラウンドスレッド</b>で
 * 呼び、結果だけを描画スレッドへ渡す。描画スレッドでここを呼ぶと、取得の間ゲームが止まる。
 *
 * <p>制限（すべて上限を超えたら読まずに失敗する）:
 * <ul>
 *   <li>サイズ: {@link #MAX_BYTES}（既定 64 MiB）。宣言された Content-Length と、実際に読んだ量の両方を見る</li>
 *   <li>時間: 接続 {@link #CONNECT_TIMEOUT}、全体 {@link #REQUEST_TIMEOUT}</li>
 *   <li>HTTP: 200 以外は失敗。リダイレクトは https のままのものだけ（HttpClient の既定）</li>
 * </ul>
 * 失敗は例外ではなく `code` で返す。値（パス・URL）はログへ出さない。
 */
public final class AvatarLoader {

    /** 既定の上限（バイト）。 */
    public static final long MAX_BYTES = 64L * 1024 * 1024;
    public static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(10);
    public static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(30);

    public static final int OK = 0;
    public static final int ERR_IO = -1;
    public static final int ERR_TOO_LARGE = -2;
    public static final int ERR_HTTP = -3;
    public static final int ERR_TIMEOUT = -4;
    public static final int ERR_INTERRUPTED = -5;
    public static final int ERR_NOT_FOUND = -6;

    private AvatarLoader() {
    }

    /** 取得結果。`bytes` は `code == OK` のときだけある。 */
    public record Fetched(int code, byte[] bytes) {
        public boolean ok() {
            return code == OK;
        }
    }

    /** 読み込み結果。`model` は GLB として読めたときだけある。 */
    public record Loaded(int code, GlbModel model) {
        public boolean ok() {
            return code == OK;
        }
    }

    /** 既定の上限で取得する。 */
    public static Fetched fetch(AvatarSource source) {
        return fetch(source, MAX_BYTES);
    }

    /** 上限を指定して取得する（テスト・設定用）。 */
    public static Fetched fetch(AvatarSource source, long maxBytes) {
        if (source == null) {
            return new Fetched(ERR_IO, null);
        }
        if (source.kind() == AvatarSource.Kind.FILE) {
            return readFile(Path.of(source.value()), maxBytes);
        }
        return fetchUrl(URI.create(source.value()), maxBytes, HttpClient.newBuilder()
                .connectTimeout(CONNECT_TIMEOUT)
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build());
    }

    /**
     * URL を取得する。`allowPlainHttp` は<b>テスト専用</b>（ローカルの試験サーバーへ向けるため）。
     * 本番経路（{@link #fetch(AvatarSource, long)}）は https だけを受ける。
     */
    public static Fetched fetchUrlForTest(URI uri, long maxBytes) {
        return fetchUrl(uri, maxBytes, HttpClient.newBuilder()
                .connectTimeout(CONNECT_TIMEOUT)
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build());
    }

    /** 取得したバイト列を GLB として読む。 */
    public static Loaded load(byte[] glb) {
        GlbModel.Result result = GlbModel.parse(glb);
        return result.ok() ? new Loaded(OK, result.model()) : new Loaded(result.code(), null);
    }

    /** 上限つきでファイルを読む。 */
    static Fetched readFile(Path path, long maxBytes) {
        try {
            if (!Files.isRegularFile(path)) {
                return new Fetched(ERR_NOT_FOUND, null);
            }
            if (Files.size(path) > maxBytes) {
                return new Fetched(ERR_TOO_LARGE, null);
            }
            try (InputStream in = Files.newInputStream(path)) {
                return new Fetched(OK, readLimited(in, maxBytes, OptionalLong.empty()));
            }
        } catch (NoSuchFileException error) {
            return new Fetched(ERR_NOT_FOUND, null);
        } catch (TooLargeException error) {
            return new Fetched(ERR_TOO_LARGE, null);
        } catch (IOException error) {
            return new Fetched(ERR_IO, null);
        }
    }

    private static Fetched fetchUrl(URI uri, long maxBytes, HttpClient client) {
        try {
            HttpRequest request = HttpRequest.newBuilder(uri)
                    .timeout(REQUEST_TIMEOUT)
                    .GET()
                    .build();
            HttpResponse<InputStream> response = client.send(request,
                    HttpResponse.BodyHandlers.ofInputStream());
            try (InputStream body = response.body()) {
                if (response.statusCode() != 200) {
                    return new Fetched(ERR_HTTP, null);
                }
                HttpHeaders headers = response.headers();
                OptionalLong declared = headers.firstValueAsLong("Content-Length");
                if (declared.isPresent() && declared.getAsLong() > maxBytes) {
                    return new Fetched(ERR_TOO_LARGE, null);
                }
                return new Fetched(OK, readLimited(body, maxBytes, declared));
            }
        } catch (TooLargeException error) {
            return new Fetched(ERR_TOO_LARGE, null);
        } catch (java.net.http.HttpTimeoutException error) {
            return new Fetched(ERR_TIMEOUT, null);
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            return new Fetched(ERR_INTERRUPTED, null);
        } catch (IOException | IllegalArgumentException | SecurityException error) {
            return new Fetched(ERR_IO, null);
        }
    }

    /** `maxBytes` を超えたら読まずに投げる（制御用の内部例外）。 */
    private static final class TooLargeException extends IOException {
        private static final long serialVersionUID = 1L;
    }

    private static byte[] readLimited(InputStream in, long maxBytes, OptionalLong hint) throws IOException {
        int initial = (int) Math.min(hint.orElse(64 * 1024L), Math.min(maxBytes, Integer.MAX_VALUE - 8));
        byte[] buffer = new byte[Math.max(initial, 1)];
        int length = 0;
        while (true) {
            if (length == buffer.length) {
                if (buffer.length >= maxBytes) {
                    // 上限ちょうどまで読み、さらに 1 バイトあれば超過。
                    if (in.read() < 0) {
                        break;
                    }
                    throw new TooLargeException();
                }
                int grown = (int) Math.min(maxBytes, Math.max(buffer.length * 2L, 1));
                buffer = java.util.Arrays.copyOf(buffer, grown);
            }
            int n = in.read(buffer, length, buffer.length - length);
            if (n < 0) {
                break;
            }
            length += n;
        }
        return java.util.Arrays.copyOf(buffer, length);
    }

    /** GLB から、描画に使うプリミティブを 1 つ取り出す（既定はメッシュ 0・プリミティブ 0）。 */
    public static Primitive firstPrimitive(GlbModel model) {
        return model.primitive(0, 0);
    }
}

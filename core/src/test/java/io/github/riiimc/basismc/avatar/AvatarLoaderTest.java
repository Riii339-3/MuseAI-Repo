package io.github.riiimc.basismc.avatar;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sun.net.httpserver.HttpServer;
import io.github.riiimc.basismc.avatar.AvatarLoader.Fetched;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class AvatarLoaderTest {

    @TempDir
    Path dir;

    private HttpServer server;

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/ok.glb", exchange -> {
            byte[] body = GlbModelTest.triangle(GlbModelTest.JSON, GlbModelTest.triangleBin());
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        });
        server.createContext("/missing", exchange -> {
            exchange.sendResponseHeaders(404, -1);
            exchange.close();
        });
        server.createContext("/big", exchange -> {
            byte[] body = new byte[4096];
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        });
        server.start();
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    private URI url(String path) {
        return URI.create("http://127.0.0.1:" + server.getAddress().getPort() + path);
    }

    @Test
    void readsGlbFromFileAndExtractsTriangle() throws IOException {
        Path file = dir.resolve("avatar.glb");
        Files.write(file, GlbModelTest.triangle(GlbModelTest.JSON, GlbModelTest.triangleBin()));
        AvatarSource.Result parsed = AvatarSource.parse(file.toString());
        assertTrue(parsed.ok());

        Fetched fetched = AvatarLoader.fetch(parsed.source());
        assertEquals(AvatarLoader.OK, fetched.code());
        AvatarLoader.Loaded loaded = AvatarLoader.load(fetched.bytes());
        assertTrue(loaded.ok());
        assertArrayEquals(new int[] {0, 1, 2}, AvatarLoader.firstPrimitive(loaded.model()).indices());
    }

    @Test
    void missingFileIsNotFound() {
        Path file = dir.resolve("none.glb");
        AvatarSource source = AvatarSource.parse(file.toString()).source();
        assertEquals(AvatarLoader.ERR_NOT_FOUND, AvatarLoader.fetch(source).code());
    }

    @Test
    void fileOverLimitIsRejectedBeforeReading() throws IOException {
        Path file = dir.resolve("big.glb");
        Files.write(file, new byte[200]);
        assertEquals(AvatarLoader.ERR_TOO_LARGE, AvatarLoader.readFile(file, 100).code());
        assertEquals(AvatarLoader.OK, AvatarLoader.readFile(file, 200).code());
    }

    @Test
    void urlFetchesBody() {
        Fetched fetched = AvatarLoader.fetchUrlForTest(url("/ok.glb"), AvatarLoader.MAX_BYTES);
        assertEquals(AvatarLoader.OK, fetched.code());
        assertTrue(AvatarLoader.load(fetched.bytes()).ok());
    }

    @Test
    void urlNon200IsHttpError() {
        assertEquals(AvatarLoader.ERR_HTTP, AvatarLoader.fetchUrlForTest(url("/missing"), 1024).code());
    }

    @Test
    void urlOverLimitIsRejected() {
        assertEquals(AvatarLoader.ERR_TOO_LARGE, AvatarLoader.fetchUrlForTest(url("/big"), 1000).code());
    }

    @Test
    void notGlbBytesReportGlbError() {
        AvatarLoader.Loaded loaded = AvatarLoader.load("not a glb".getBytes());
        assertEquals(GlbModel.ERR_SHORT, loaded.code());
        assertEquals(null, loaded.model());
    }

    @Test
    void nullSourceIsIoError() {
        assertEquals(AvatarLoader.ERR_IO, AvatarLoader.fetch(null).code());
    }
}

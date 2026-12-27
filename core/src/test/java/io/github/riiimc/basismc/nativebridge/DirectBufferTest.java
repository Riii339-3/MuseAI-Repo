package io.github.riiimc.basismc.nativebridge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.ByteBuffer;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

/** ダイレクトバッファ経由の一括転送（U-17 / P2-5）。ネイティブが無い環境ではスキップする。 */
class DirectBufferTest {

    private static final boolean NATIVE_REQUIRED = "1".equals(System.getenv("BASISMC_NATIVE_REQUIRED"));

    private static void requireNative() {
        boolean loaded = NativeBridge.tryLoad();
        if (NATIVE_REQUIRED) {
            assertTrue(loaded, "ネイティブライブラリを読み込めません: " + NativeBridge.statusMessage());
        } else {
            Assumptions.assumeTrue(loaded, "ネイティブライブラリが無いためスキップ（ローカル実行）");
        }
    }

    @Test
    void readsAndWritesThroughTheSameMemory() {
        requireNative();
        long ptr = NativeBridge.bmcAnimBufferNew(8);
        assertTrue(ptr != 0L, "バッファを確保できません");
        try {
            ByteBuffer buffer = NativeBridge.direct(ptr, 8);
            assertNotNull(buffer);
            // Java から書いて、スカラー経路（JNI）で読む。
            buffer.putFloat(3 * Float.BYTES, 2.5f);
            assertEquals(2.5f, NativeBridge.bmcAnimBufferGet(ptr, 8, 3), 1e-6f);
            // スカラー経路で書いて、Java から読む。
            assertEquals(0, NativeBridge.bmcAnimBufferSet(ptr, 8, 4, -1.25f));
            assertEquals(-1.25f, buffer.getFloat(4 * Float.BYTES), 1e-6f);
            // 触っていない要素は 0 のまま。
            assertEquals(0f, buffer.getFloat(0), 1e-6f);
        } finally {
            NativeBridge.bmcAnimBufferFree(ptr, 8);
        }
    }

    @Test
    void rejectsBadArguments() {
        requireNative();
        assertNull(NativeBridge.direct(0L, 8));
        assertNull(NativeBridge.direct(1L, 0));
    }
}

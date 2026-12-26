package io.github.riiimc.basismc.nativebridge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

class NativeBridgeTest {

    /** CI では「ネイティブが無い」を理由にしたスキップを許さない。 */
    private static final boolean NATIVE_REQUIRED = "1".equals(System.getenv("BASISMC_NATIVE_REQUIRED"));

    @Test
    void loadsAndReportsAbiVersion() {
        boolean loaded = NativeBridge.tryLoad();
        if (NATIVE_REQUIRED) {
            assertTrue(loaded, "ネイティブライブラリを読み込めません: " + NativeBridge.statusMessage());
        } else {
            Assumptions.assumeTrue(loaded, "ネイティブライブラリが無いためスキップ（ローカル実行）");
        }
        assertTrue(NativeBridge.isLoaded());
        assertEquals(NativeBridge.EXPECTED_ABI_VERSION, NativeBridge.bmcAbiVersion());
    }

    @Test
    void statusMessageIsSafe() {
        NativeBridge.tryLoad();
        String message = NativeBridge.statusMessage();
        assertTrue(message.endsWith("。"), message);
        // 環境変数やファイルパスを文言に混ぜない
        assertTrue(!message.contains("/"), message);
        assertTrue(!message.contains("\\"), message);
        assertTrue(!message.contains(".so"), message);
    }
}

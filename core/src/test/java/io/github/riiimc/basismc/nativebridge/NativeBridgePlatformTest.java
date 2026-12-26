package io.github.riiimc.basismc.nativebridge;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/**
 * jar 内のディレクトリ名（{@code basismc/native/<key>/}）の決定規則。
 *
 * <p>ここが {@code core/build.gradle} のマッピングとずれると、配布物でライブラリを
 * 見つけられなくなる。両者は CI のロード試験で突き合わせる。
 */
class NativeBridgePlatformTest {

    @Test
    void linuxX64() {
        assertEquals("linux-x86_64", NativeBridge.platformKey("Linux", "amd64"));
    }

    @Test
    void linuxArm64() {
        assertEquals("linux-aarch64", NativeBridge.platformKey("Linux", "aarch64"));
    }

    @Test
    void windowsX64() {
        assertEquals("windows-x86_64", NativeBridge.platformKey("Windows 11", "amd64"));
    }

    @Test
    void macArm64() {
        assertEquals("macos-aarch64", NativeBridge.platformKey("Mac OS X", "aarch64"));
        assertEquals("macos-aarch64", NativeBridge.platformKey("Darwin", "arm64"));
    }

    @Test
    void unsupportedPlatformIsMarked() {
        assertEquals("unknown-unknown", NativeBridge.platformKey("Plan9", "vax"));
    }
}

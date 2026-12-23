plugins {
    java
    id("net.neoforged.moddev") version "2.0.115"
    id("dev.nativebridge")
}

group = "com.example"
version = "1.0.0"

java.toolchain.languageVersion = JavaLanguageVersion.of(21)

neoForge {
    version = "21.1.77"

    mods.create("nbexample") {
        sourceSet(sourceSets.main.get())
    }
    runs {
        create("client") { client() }
        create("server") { server() }
        create("gameTestServer") { type = "gameTestServer" }
    }
}

nativeBridge {
    // Same id as in NativeBridge.load(...) and as the CMake target.
    id = "nbexample"
    // One of the two is enough. A mod with both loads the Rust library as "nbexample_rust".
    cmake {
        enabled = true
    }
    rust {
        enabled = true
    }
}

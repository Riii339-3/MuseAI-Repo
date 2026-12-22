# NativeBridge

Gradle の依存関係にある Java クラスから、型付きの C++ API を自動生成します。Minecraft、NeoForge、他の Mod、外部ライブラリをすべて同じ仕組みで扱い、クラスごとのラッパーは書きません。

```cpp
for (const ServerPlayer& player : server.getPlayerList().getPlayers()) {
    player.sendSystemMessage(Component::literal("Hello from C++"));
}
```

> **状態:** 合成したクラス群と実在のライブラリ (Netty、Guava、Scala など) で検証済みです。実際の Minecraft / NeoForge / ModDevGradle ではまだ実行していません。詳しくは [docs/design.md](docs/design.md#検証状況) を参照してください。

## 使い方

必要なもの: JDK 21、CMake 3.25 以上、C++20 コンパイラ。まだ公開していないため、`includeBuild` で取り込むか、`./gradlew publishToMavenLocal` で手元に入れて使います。動く形の全体は [examples/neoforge-mod](examples/neoforge-mod) にあります。

**1. `build.gradle.kts`**

```kotlin
plugins {
    id("net.neoforged.moddev") version "2.0.115"
    id("dev.nativebridge")
}

nativeBridge {
    id = "examplemod"          // NativeBridge.load に渡す名前
    cmake { enabled = true }   // Gradle から C++ をビルドし、JAR に同梱する
}
```

**2. `CMakeLists.txt`**

```cmake
cmake_minimum_required(VERSION 3.25)
project(examplemod LANGUAGES CXX)
include(build/generated/nativebridge/cmake/NativeBridgeGenerated.cmake)
nativebridge_add_library(examplemod src/main/cpp/main.cpp)
```

**3. Java 側**

```java
public final class ExampleMod {
    static { NativeBridge.load(ExampleMod.class, "examplemod"); }
    private static native void onServerStarted(MinecraftServer server);
}
```

**4. C++ 側**

```cpp
#include <nativebridge/minecraft/server/MinecraftServer.hpp>
using namespace nativebridge;

static void JNICALL onServerStarted(JNIEnv* e, jclass, jobject raw) {
    nativeBoundary(e, [&] {                                   // C++ 例外を Java 例外に変換する
        const minecraft::server::MinecraftServer server(borrow, raw);
        // ...
    });
}

NATIVEBRIDGE_ON_LOAD() {
    registerNatives(JavaClass::forName("com.example.ExampleMod"),
                    {{"onServerStarted", "(Lnet/minecraft/server/MinecraftServer;)V", (void*)&onServerStarted}});
}
```

**5. IDE:** `./gradlew generateNativeBridge` を一度実行してから、`CMakeLists.txt` を CMake 対応の IDE で開きます。専用プラグインは不要です。

## 生成される API

| Java | C++ |
|---|---|
| `net.minecraft.core.BlockPos` | `nativebridge::minecraft::core::BlockPos` |
| `Map.Entry` | `Map_Entry`、または `Map<>::Entry` |
| `new BlockPos(1, 2, 3)` | `BlockPos::new_(1, 2, 3)` |
| `static final` の定数値 | `static constexpr` |
| その他の `static final` フィールド | `BlockPos::ZERO()` |
| フィールド `x` | `get_x()` / `set_x(v)` |
| `List<ServerPlayer>` | `java::util::List<ServerPlayer>` (範囲 for 可) |
| `int[]`、`T[]` | `JavaArray<int32_t>`、`JavaArray<T>` |
| C++ の予約語 (`delete` など) | 末尾に `_` (`delete_`) |
| 除外した型、存在しない型 | `JavaObject` |

- **オブジェクトの寿命:** 生成クラスの値は JNI のローカル参照です。native 呼び出しの後まで保持する場合や別スレッドに渡す場合は `Global<T>`、弱参照は `Weak<T>` を使います。
- **例外:** Java の例外は `JavaException` として届きます。null への呼び出しは `NullObjectError`、実行時に存在しないメンバーは `LinkError` です。
- **型変換:** `obj.as<T>()`、`obj.instanceOf<T>()`。
- **生成されていないメンバー:** `obj.call<R>("name", "(I)V", ...)`、`obj.getField<T>("name", "I")`。
- **include:** 1 つのヘッダーで、戻り値を 3 段先までたどれます。範囲外の型のメソッドを呼ぶと、「inline 関数が未定義」という警告かリンクエラーになります。その型のヘッダーを include してください。

## 設定

すべて省略可能です。既定では、すべての依存関係の公開 API を生成します。

```kotlin
nativeBridge {
    scan {
        mode = ScanMode.ALL_DEPENDENCIES   // REACHABLE: roots(...) から到達可能な型だけ / HYBRID: Jenny だけ絞る
        includeTransitive = true
        members { includeProtected = false }
    }
    exclude {
        packages("com.example.internal")
        classes("com.example.Foo", "*.impl.*")
        members { methods("com.example.Bar#debug*"); fields("com.example.Bar#cache") }
        dependencies("org.scala-lang:*")
        jars("annotations-*.jar")
    }
    cpp {
        namespace("com.simibubi.create", "create")
        includeDepth = 3                   // 小さくするとコンパイルが速くなる
    }
    mappingFile = file("named-to-runtime.tsrg")   // 実行時の名前が違う環境でだけ必要
    jenny { enabled = true }               // Jenny の生プロキシも生成する
}
```

`ScanMode` には `import dev.nativebridge.gradle.ScanMode` が必要です。

起動時に生成 API 全体を照合するには `-Dnativebridge.verify=true` を付けます。全クラスを読み込むため、CI や開発時向けです。通常は、各メンバーを初回使用時に確認します。

## 開発

```
./gradlew build                        # 単体テスト
./gradlew -p integration-test check    # プラグイン → 生成 → CMake → JVM 上で実行
./gradlew -p integration-test check -Pjenny=true
```

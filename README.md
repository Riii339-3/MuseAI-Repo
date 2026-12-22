# NativeBridge

Java と C++ を双方向につなぐ JNI ブリッジです。ラッパーは手で書きません。

- **C++ → Java を呼ぶ:** Gradle の依存関係にある Java クラスから、型付きの C++ API を生成します。Minecraft、NeoForge、他の Mod、外部ライブラリをすべて同じ仕組みで扱います。
- **Java → C++ を呼ぶ:** C++ のクラス宣言から、Java クラスと JNI の登録コードを生成します。

```cpp
for (const ServerPlayer& player : server.getPlayerList().getPlayers()) {
    player.sendSystemMessage(Component::literal("Hello from C++"));
}
```

> **状態:** GitHub Actions の Windows、macOS、Linux で、Minecraft 1.21.1 / NeoForge のサーバーを起動するゲームテストまで確認しています。詳しくは [docs/design.md](docs/design.md#検証状況) を参照してください。

## 使い方

必要なもの: JDK 21、CMake 3.25 以上、C++20 コンパイラ、Clang。Clang は C++ の宣言を読むためだけに使うので、ビルドは MSVC や GCC でも構いません。まだ公開していないため、`includeBuild` で取り込むか、`./gradlew publishToMavenLocal` で手元に入れて使います。動く形の全体は [examples/neoforge-mod](examples/neoforge-mod) にあります。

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
nativebridge_add_library(examplemod src/main/cpp/Natives.cpp)
```

**3. C++ 側:** `src/main/cpp/Natives.hpp` に宣言し、`Natives.cpp` に普通の C++ として実装します。

```cpp
#pragma once
#include <nativebridge/minecraft/server/MinecraftServer.hpp>
#include <nativebridge/runtime/Native.hpp>

/// このコメントは Java の Javadoc になる
NB_NATIVE_CLASS("com.example.Natives")
class Natives {
public:
    NB_NATIVE_STATIC static int add(int a, int b);
    NB_NATIVE_STATIC static void onServerStarted(const nativebridge::minecraft::server::MinecraftServer& server);
};
```

**4. Java 側:** `com.example.Natives` は生成されるので、そのまま呼べます。

```java
public final class ExampleMod {
    static { NativeBridge.load(ExampleMod.class, "examplemod"); }

    static void started(MinecraftServer server) {
        Natives.onServerStarted(server);
    }
}
```

**5. IDE:** Gradle の同期時に生成されます。手動なら `./gradlew generateNativeBridge` です。その後、`CMakeLists.txt` を CMake 対応の IDE で開きます。専用プラグインは不要です。

## C++ で定義する Java クラス

宣言は `src/main/cpp` 以下の**ヘッダー**に書きます。

| マクロ | 付ける場所 | Java 側 |
|---|---|---|
| `NB_NATIVE_CLASS("com.example.Name")` | クラス | `public final class Name` |
| `NB_NATIVE_STATIC` | public な static 関数 | `static native` メソッド |
| `NB_NATIVE_METHOD` | public なメンバー関数 | `native` メソッド |
| `NB_NATIVE_CONSTRUCTOR` | public なコンストラクタ | コンストラクタ |
| `NB_JAVA_NAME("name")` | 上のマクロの前 | Java での名前を変える |
| `NB_JAVA_ACCESS("package")` | 上のマクロの前 | 可視性 (`public`、`protected`、`package`、`private`) |

コンストラクタを公開すると、Java のオブジェクトが C++ のオブジェクトを所有します。Java クラスは `AutoCloseable` になり、`close()` か GC で C++ のデストラクタが呼ばれます。

| C++ | Java |
|---|---|
| `bool`、`char16_t`、`float`、`double` | `boolean`、`char`、`float`、`double` |
| `std::int8_t` / `int16_t` / `int32_t` / `int64_t` | `byte` / `short` / `int` / `long` |
| `std::string`、`std::string_view`、`JavaString` | `String` |
| `std::vector<T>` (コピー)、`JavaArray<T>` (参照) | `T[]` |
| 生成された Java クラスの型、`JavaObject`、`JavaClass` | 対応するクラス、`Object`、`Class<?>` |
| コンストラクタを公開した native クラスの `T&` (引数だけ) | その Java クラス |

- C++ の例外は Java の例外になります。`std::string` や `std::vector` に null を渡すと `NullPointerException` です。null を受け取るには `JavaString` などを使います。
- `long` (OS によって幅が違う)、符号なし整数、ポインター、非 const 参照は使えません。ビルド時に、行番号と代わりの型を示します。
- 自分で JNI 関数を書く場合は、`NATIVEBRIDGE_ON_LOAD` の中で `registerNatives` を呼びます。

## 生成される C++ API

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
- **`compileOnly` の依存:** 実行時に存在するとは限りません。使う前に `isAvailable<T>()` で確認してください。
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
    nativeApi {                            // C++ のクラス宣言の読み取り
        sourceDirectories.from("src/native")   // 既定は src/main/cpp
        clang = "/opt/llvm/bin/clang++"        // 自動で見つからない場合だけ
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
./gradlew -p examples/neoforge-mod runGameTestServer    # 実物の Minecraft で実行
```

最後の 1 つは Java 21 が必要です。CI は同じ内容を 3 つの OS で実行します。

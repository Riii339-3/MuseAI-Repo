# NativeBridge

Java と C++ / Rust を双方向につなぐ JNI ブリッジです。ラッパーは手で書きません。

- **C++ / Rust → Java を呼ぶ:** Gradle の依存関係にある Java クラスから、型付きの API を生成します。Minecraft、NeoForge、他の Mod、外部ライブラリをすべて同じ仕組みで扱います。
- **Java → C++ / Rust を呼ぶ:** C++ のクラス宣言や Rust の属性から、Java クラスと JNI の登録コードを生成します。

```cpp
for (const ServerPlayer& player : server.getPlayerList().getPlayers()) {
    player.sendSystemMessage(Component::literal("Hello from C++"));
}
```

```rust
for player in &server.get_player_list()?.get_players()? {
    player?.send_system_message(Component::literal("Hello from Rust"))?;
}
```

片方だけでも、同じプロジェクトで両方でも使えます。どちらもネイティブコードにコンパイルされます。

> **状態:** GitHub Actions の Windows、macOS、Linux で、Minecraft 1.21.1 / NeoForge のサーバーを起動するゲームテストまで確認しています。IntelliJ の画面上での動作は未確認です。詳しくは [docs/design.md](docs/design.md#検証状況) を参照してください。

まだ公開していないため、`includeBuild` で取り込むか、`./gradlew publishToMavenLocal` で手元に入れて使います。両方の言語を使う例の全体は [examples/neoforge-mod](examples/neoforge-mod) にあります。

## C++ で使う

必要なもの: JDK 21、CMake 3.25 以上、C++20 コンパイラ、Clang。Clang は C++ の宣言を読むためだけに使うので、ビルドは MSVC や GCC でも構いません。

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

### C++ で定義する Java クラス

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

### 生成される C++ API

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

## Rust で使う

必要なもの: JDK 21、Rust 1.82 以上 (stable)。CMake と Clang は不要です。

**1. `build.gradle.kts`**

```kotlin
nativeBridge {
    id = "examplemod"
    rust { enabled = true }    // Cargo でビルドし、JAR に同梱する
}
```

**2. `src/main/rust/Cargo.toml`**

```toml
[package]
name = "examplemod"
version = "1.0.0"
edition = "2021"

[lib]
crate-type = ["cdylib"]

[dependencies]
nativebridge = { path = "../../../build/generated/nativebridge-rust/nativebridge" }
```

**3. `src/main/rust/src/lib.rs`**

```rust
use nativebridge::minecraft::server::MinecraftServer;
use nativebridge::prelude::*;

nativebridge::library!();   // ライブラリに 1 つ必要

/// このコメントは Java の Javadoc になる
#[native_class(java = "com.example.RustNatives")]
pub struct RustNatives;

#[native_methods]
impl RustNatives {
    #[native_static]
    pub fn count_players(server: &MinecraftServer) -> NativeResult<i32> {
        server.get_player_list()?.get_players()?.size()
    }
}
```

**4. Java 側:** `RustNatives` は生成されるので、`RustNatives.countPlayers(server)` と呼べます。読み込みは C++ と同じ `NativeBridge.load(ExampleMod.class, "examplemod")` です。

**C++ と両方使う場合**、Rust のライブラリ名は `<id>_rust` になり、それぞれ読み込みます。

```java
NativeBridge.load(ExampleMod.class, "examplemod");
NativeBridge.loader(ExampleMod.class, "examplemod").library("examplemod_rust").load();
```

**5. IDE:** 一度 Gradle を同期するか `./gradlew generateNativeBridge` を実行してから、`src/main/rust/Cargo.toml` を Cargo プロジェクトとして開きます。生成された API は普通の依存クレートなので、補完、型検査、定義へのジャンプが使えます。

### Rust で定義する Java クラス

| 属性 | 付ける場所 | Java 側 |
|---|---|---|
| `#[native_class(java = "com.example.Name")]` | 構造体 | `public final class Name` |
| `#[native_methods]` | その `impl` ブロック (1 クラスに 1 つ) | |
| `#[native_static]` | `self` のない関数 | `static native` メソッド |
| `#[native_method]` | `&self` / `&mut self` の関数 | `native` メソッド |
| `#[native_constructor]` | `Self` を返す関数 | コンストラクタ |

- `count_players` は `countPlayers` になります。変えるには `#[native_static(name = "count")]`、可視性は `access = "package"` です。Rust 側の `pub` の有無は影響しません。
- コンストラクタのあるクラスは C++ と同じく Java が所有し、`close()` か GC で `Drop` が実行されます。複数のスレッドから呼べるように、構造体は `Send + Sync` である必要があります。
- 読み込み時に処理をするには `nativebridge::library!(on_load = 関数名)` と書きます。

| Rust | Java |
|---|---|
| `bool`、`JavaChar` (`u16` も可)、`f32`、`f64` | `boolean`、`char`、`float`、`double` |
| `i8` / `i16` / `i32` / `i64` | `byte` / `short` / `int` / `long` |
| `&str`、`String`、`JavaString` | `String` |
| `&[T]`、`Vec<T>` (コピー)、`JavaArray<T>` (参照) | `T[]` |
| 生成された Java クラスの型、`JavaObject`、`JavaClass` | 対応するクラス、`Object`、`Class<?>` |
| コンストラクタのある native クラスの `&T` / `&mut T` (引数だけ) | その Java クラス |
| `Option<T>` | null を許す |

### 生成される Rust API

| Java | Rust |
|---|---|
| `net.minecraft.core.BlockPos` | `nativebridge::minecraft::core::BlockPos` |
| `Map.Entry` | `Map_Entry` |
| `new BlockPos(1, 2, 3)` | `BlockPos::new(1, 2, 3)?` |
| `getPlayerList()` | `get_player_list()?` |
| 同名のメソッド | 引数が最も少ないものが元の名前。他は `offset_i32_i32_i32` のように引数の型が付く |
| フィールド `playerName` | `player_name()?` / `set_player_name(v)?` |
| `static` フィールド | `Example::count()?` / `Example::set_count(v)?` |
| `static final MAX_VALUE` | `Example::max_value()?`。定数値なら `Example::MAX_VALUE` も使える |
| `@Nullable` の戻り値 | `Option<T>` |
| `List<ServerPlayer>` | `java::util::List<ServerPlayer>` (`for` で回せる) |
| 予約語 (`match` など) | `r#match` |

- **引数:** 文字列は `&str` や `String`、配列はスライスをそのまま渡せます。null は `None` か `Null` です。`NativeResult` も渡せるので、`Component::literal("x")` に `?` は要りません。
- **エラー:** 戻り値の `NativeResult<T>` は `Result<T, NativeError>` です。Java の例外は `Err` になり、Java に返すと元の例外がそのまま投げられます。標準的な Rust のエラーも `?` で返せます。例外の種類は `NativeError::throw("java.lang.IllegalArgumentException", "...")` で選びます。
- **panic:** 捕まえて Java の `RuntimeException` にします。このため `panic = "abort"` はコンパイルエラーになります。
- **オブジェクトの寿命:** 値は JNI のローカル参照で、別スレッドに渡すとコンパイルエラー、呼び出しの後に使うと `IllegalStateException` です。長く持つ場合や別スレッドに渡す場合は `Global<T>`、弱参照は `Weak<T>` を使います。
- **型変換:** `obj.cast::<T>()?`、`obj.instance_of::<T>()?`。`compileOnly` のクラスは `is_available::<T>()` で確認します。
- **生成されていないメンバー:** `unsafe { obj.call::<f32>("getHealth", "()F", &[])? }`。`jni` クレートを直接使うには `with_jni` があります。

### Rust からフィールドを使う

```rust
example.set_player_name("Steve")?;             // &str、String、Option<String>、JavaString
let name: Option<String> = example.player_name()?;
example.set_position(&position)?;              // 消すには None
let scores = example.scores()?;                // Option<JavaArray<i32>>。Java の配列そのもの
let copy: Vec<i32> = scores.unwrap().to_vec()?;    // ここで初めてコピーする
let limit = Example::max_value()?;             // static
```

- **null:** null にならないと分かるフィールドは `T`、それ以外は `Option<T>` です。根拠にするのは `@NotNull` / `@Nullable` / `@NullMarked` などの注釈、`static final A = new A()` のような初期化、`Blocks` などの登録一覧です。分からない場合は `Option` にします。設定で上書きできます。注釈が誤っていて実際は null だった場合は、`ErrorKind::NullReference` のエラーになります。
- **`final`:** 読み取り専用です。`set_` は生成しません。
- **同名のメソッドがある場合:** メソッドが元の名前を使い、フィールドは `field_value()` / `set_field_value(v)` になります。setter も、`set_value` というメソッドがあれば `set_field_value` です。
- **親クラスの隠れたフィールド:** 親クラス名を前に付けます。`Parent.value` は `child.parent_value()?` です。隠れていなければ `child.value()?` のまま使えます。
- **名前の指定:** `rust { fieldName("com.example.Example#value", "raw_value") }`。IDE では Java の名前でも検索できます (`#[doc(alias)]`)。
- **`char`:** Rust の `char` とは違い UTF-16 の 1 単位なので、`JavaChar(u16)` 型です。`to_char()` と `JavaChar::try_from('x')` で変換します。
- **`volatile`:** JNI の通常の読み書きです。Java の `volatile` と同じ順序の保証はしません。
- **公開範囲:** 既定では `public` だけです。`protected` などは `scan { members { ... } }` で有効にします。生成しないフィールドは `unsafe { obj.get_field::<i32>("hidden", "I")? }` で読めます。
- **エラーの分類:** `error.kind()` が `ErrorKind::FieldNotFound`、`NullReference`、`JavaException` などを返します。

**v0.4 からの移行:** `get_x()` は、その名前が空いている限り非推奨として残り、動作は変わりません。例外は `static final` のオブジェクトを読む `BlockPos::zero()` のような関数です。名前が同じなので、null でないと分からない場合だけ戻り値が `Option` に変わりました。

## 設定

すべて省略可能です。既定では、すべての依存関係の公開 API を生成します。

```kotlin
nativeBridge {
    scan {
        mode = ScanMode.ALL_DEPENDENCIES   // REACHABLE: roots(...) から到達可能な型だけ / HYBRID: Jenny だけ絞る
        includeTransitive = true
        members { includeProtected = false; includeSynthetic = false }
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
    rust {
        crateDirectory = file("src/main/rust")
        features.add("extra")
        profile = "release"                // Cargo のプロファイル
        targets.add("aarch64-unknown-linux-gnu")   // 既定はこのマシン。指定したものだけをビルドする
        environment.put("CARGO_TARGET_AARCH64_UNKNOWN_LINUX_GNU_LINKER", "aarch64-linux-gnu-gcc")
        module("com.simibubi.create", "create")    // 既定は cpp の namespace と同じ
        fieldName("com.example.Example#value", "raw_value")   // フィールドの Rust での名前
        nonNullFields("com.example.Example#name", "com.example.api.*#*")   // Option にしない
        nullableFields("com.example.Example#cache")    // 注釈より優先して Option にする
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
cargo test --manifest-path rust/Cargo.toml
cargo test --manifest-path rust/nativebridge-scan/Cargo.toml
./gradlew -p integration-test check    # プラグイン → 生成 → CMake / Cargo → JVM 上で実行
./gradlew -p integration-test check -Pjenny=true
./gradlew -p examples/neoforge-mod runGameTestServer    # 実物の Minecraft で実行
```

`integration-test` には CMake、Clang、Rust がすべて必要です。最後の 1 つは Java 21 も必要です。CI は同じ内容を 3 つの OS で実行します。

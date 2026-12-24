# NativeBridge の設計と検証状況

設計書 v0.5.0 に対する実装の記録です。使い方は [README](../README.md) を参照してください。

## 構成

| ディレクトリ | 役割 |
|---|---|
| `gradle-plugin` | `compileClasspath` を取得し、生成器を別プロセスで実行する。Minecraft 固有の処理はない |
| `generator` | **Java → C++:** ASM で走査 → クラス DB → 除外・到達判定 → C++、メタデータ、CMake。同じ DB から Rust のクレートも出力。**C++ → Java:** Clang AST → Java クラス、JNI 登録コード。Rust の宣言も同じ形式にして同じ処理で Java にする |
| `runtime` | C++ ヘッダーのみの JNI ランタイム。生成物と一緒に出力される |
| `rust/nativebridge` | Rust の JNI ランタイム。生成されたクラスはこのクレートの中に入る |
| `rust/nativebridge-macros` | `#[native_class]`、`#[native_methods]`、`library!` |
| `rust/nativebridge-syntax` | 属性の解釈。マクロと走査器の両方が使うので、解釈が食い違わない |
| `rust/nativebridge-scan` | Rust のソースから公開する関数を読み取る。Gradle が実行する |
| `bootstrap` | Mod に同梱する Java クラス。ライブラリの読み込み、ClassLoader・名前対応表の受け渡し、C++ オブジェクトの後始末を行う |
| `integration-test` | 実際のプラグインを使ったエンドツーエンドテスト |

## Gradle タスク

| タスク | 出力 (`build/generated/` 以下) |
|---|---|
| `generateNativeBindings` | `nativebridge/`: C++ API、ランタイム、クラス DB (`metadata/classes.json`)、CMake |
| `generateNativeDeclarations` | `nativebridge-declarations/`: Java クラスと `metadata/natives.json` |
| `generateNativeRegistration` | `nativebridge-registration/`: JNI 関数と `RegisterNatives` の表 |
| `generateNativeBridge` | 上の 3 つをまとめて実行。IDE の同期時にも動く |
| `buildNativeLibrary` | CMake によるビルド (`cmake.enabled` のとき) |

Rust のタスクは設計書の案の名前です。`rust.enabled` のときに、この順で動きます。

| タスク | 役割 |
|---|---|
| `resolveRustToolchain` | Cargo とターゲットを調べる |
| `generateRustBindings` | `nativebridge-rust/`: 型付き API を含むクレート |
| `resolveCargoMetadata` | `cargo metadata` で、対象のクレートとローカルの依存クレートを調べる |
| `scanRustNativeApi` | 属性の付いた関数を読み取る |
| `generateRustDeclarations` | `nativebridge-rust-declarations/`: Java クラス |
| `generateRustRegistration` | `nativebridge-rust-registration/`: `library!` が読む一覧 |
| `buildRustNative` | `cargo build` |
| `packageRustNative` | JAR に入る場所へ配置 |

v0.3 のタスク案のうち、`resolveNativeClasspath`、`resolveNativeMappings`、`scanNativeClasses`、`analyzeNativeReachability`、`generateNativeRuntime`、`configureNativeCmake` は `generateNativeBindings` の内部処理です。分けると、走査結果をタスク間で何度も書き出して読み直すことになります。プロキシの 2 つは、任意機能の `generateJennyProxies` に当たります。

変更のないファイルは書き換えないため、C++ の差分ビルドと IDE の索引が保たれます。

## 主な設計判断

**ヘッダーを 3 つに分ける。** Java のクラスは循環参照しますが、C++ のヘッダーは循環できません。`detail/decl` (宣言)、`detail/impl` (本体)、公開ヘッダーに分け、公開ヘッダーは戻り値の型を `includeDepth` 段まで含めます。1 ヘッダーの上限は `maxIncludes` (JDK の型を除いて 200) です。

**C++ の継承は親クラスだけ。** インターフェースは暗黙変換で表し、そのメソッドはクラスに取り込みます。多重継承による曖昧さを避けるためです。

**マッピングは推測しない。** 対応表があるときは、起動時に実際のクラスファイルを見て、どちらの名前が使われているかを判定します。クラスは読み込まないので Mixin に影響しません。判定できなければ読み込みを中止します。

**ビルドの不一致は読み込み時に止める。** API と対応表のハッシュをライブラリと JAR の両方に埋め込み、照合します。

**全メンバーの照合は任意。** 起動のたびに全クラスを読み込むと Mixin の適用順を乱します。また、クライアント専用クラスはサーバーに存在しません。そのため通常は初回使用時に確認し、全照合は `-Dnativebridge.verify=true` で行います。Minecraft / NeoForge のバージョン違いは警告にとどめます。

**C++ の宣言は Clang に 2 回読ませる。** 1 回目で印の付いた関数を見つけ、2 回目で引数と戻り値の型を完全修飾名に解決します。別名や `using` を使っていても、正しい型になります。Clang がなければ、印の付いたクラスがある場合に限りビルドが止まります。

**登録は関数名に頼らない。** 生成した表を `RegisterNatives` に渡します。Java の宣言と登録コードは同じ `natives.json` から作るので、食い違いません。

**C++ オブジェクトは Java が所有する。** `close()` を優先し、忘れた分は `Cleaner` が GC 後に破棄します。閉じた後の呼び出しは `IllegalStateException` です。

**`compileOnly` は区別する。** 実行時のクラスパスにないクラスには印を付け、ヘッダーのコメント、クラス DB、ビルドログに示します。全メンバーの照合からは除外します。

**JavaPoet は使わない。** 生成する Java は宣言だけなので、依存を増やすほどの利点がありません。

**Jenny は既定で無効。** 型付き API は独自の生成器だけで完結します。Jenny を有効にすると `jobject` ベースのプロキシが追加されます。

### Rust

**普通の Cargo クレートとして出力する。** Mod のクレートは path 依存で参照するだけです。IDE も Cargo も特別扱いを必要としません。

**使うクラスだけをコンパイルする。** Minecraft 全体では数万クラスになり、全部を rustc に渡すと時間もメモリも足りません (約 2,400 クラスで 1 分、2.4 GB)。`build.rs` が Mod のソースに現れる名前を集め、対応するクラスとメンバーだけを含めます。rust-analyzer と IntelliJ の検査には全クラスを見せるので、まだ使っていないクラスも補完に出ます。

**Java の宣言はソースから、変換コードはマクロから作る。** Java は Rust より先にコンパイルされるため、Rust のコンパイル結果からは作れません。そこで走査器がソースを直接読みます。両者が違う型だと判断した場合は、ライブラリの読み込み時にシグネチャを照合して止めます。

**継承は `Deref`、代入可能性は `Is<T>`。** 親クラスのメソッドは `Deref` で呼べます。引数は `impl Arg<T>` で受けるので、子クラスやインターフェースの実装も、変換なしで型検査を受けて渡せます。

**参照の誤用を検出する。** ローカル参照は `Send` ではなく、別スレッドに渡せません。`thread_local!` などに隠して呼び出しの後に使った場合は、番号の照合で検出します。

**native オブジェクトは番号で渡す。** Java が持つのはポインターではなく表の番号です。`&mut self` の実行中に同じオブジェクトを呼ぶ場合も、Rust の借用規則を破らないように実行時に管理します。

**フィールドの名前は 1 つの規則で決める。** メソッドの名前は決して変えません。衝突したフィールドには `field_`、派生クラスに隠れたフィールドには宣言したクラスの名前を付けます。`child.field::<Parent>("value")` の形は、文字列で指定すると補完も型検査も効かないため採用していません。

**null かどうか分からなければ `Option`。** 生成時に根拠がある場合だけ `T` にします。根拠が誤っていても未定義動作にはならず、`NullReference` のエラーです。ジェネリクスのフィールドは、読み書きの両方で実際の型を確かめます。

**ID はクラスごとにまとめて持つ。** クラス、名前、ディスクリプター、static の別ごとに、初回使用時に調べて記録します。クラスと ID は 1 組で差し替えるので、複数のスレッドが同時に使っても食い違いません。JDK 以外のクラスは弱参照で持ち、ClassLoader の解放を妨げません。解放後に読み直されたときは ID も調べ直します。

**`build.rs` は使うクラスのファイルも監視する。** 目次だけを監視していたため、行の構成が変わらずに型だけが変わると古いコードが残りました (v0.4 からの不具合で、v0.5 で修正)。

**`jni` クレートは土台だけ。** スレッドの接続に使い、呼び出しはキャッシュした ID で直接行います。

## 検証状況

「CI」は GitHub Actions の Windows、macOS、Linux すべてを指します。

### C++ (設計書 v0.3 の受け入れ条件)

| 条件 | 状況 |
|---|---|
| 1. C++ から Java の static メソッドを呼ぶ | CI で確認 |
| 2. C++ から Java のインスタンスメソッドを呼ぶ | CI で確認 |
| 3. Java から C++ の native メソッドを呼ぶ | CI で確認 (static、インスタンス、コンストラクタ) |
| 4. C++ の定義から Java の native 宣言を生成 | CI で確認 |
| 5. JNI 登録コードを生成 | CI で確認 |
| 6. Gradle の依存関係から Java クラスを解析 | CI で確認 (実物の Minecraft 1.21.1 / NeoForge 21.1.77 / ModDevGradle 2.0.115) |
| 7. 生成された C++ API の IDE 補完 | clangd で確認。**IntelliJ IDEA / CLion の画面では未確認** |
| 8. Minecraft 1.21.1 NeoForge で動く | CI で確認。ゲームテスト用サーバーで C++ からプレイヤー数を取得 |

### Rust (設計書 v0.4 の受け入れ条件)

| 条件 | 状況 |
|---|---|
| cargo / rustc でコンパイルし、Java に変換せず動く | CI で確認 |
| Java から Rust の native メソッドを呼ぶ | CI で確認 (static、インスタンス、コンストラクタ) |
| Rust から Java のメソッドと Minecraft API を呼ぶ | CI で確認。ゲームテスト用サーバーでプレイヤー数の取得とチャット送信 |
| Rust から Java 宣言を生成、Java API から Rust バインディングを生成 | CI で確認 |
| Java の例外の処理、panic が JNI を越えない | CI で確認 |
| Gradle と Cargo の統合ビルド | CI で確認 |
| IDE が生成物を認識する | rust-analyzer で補完、定義へのジャンプ、診断を確認。**IntelliJ IDEA / RustRover の画面では未確認** |
| C++ の API を変えない、C++ と Rust を同じプロジェクトで使う | CI で確認。既存の C++ テストは変更なしで通る |
| Java 側の `NativeBridge` API の互換性 | CI で確認 |

### Rust のフィールド (設計書 v0.5 の受け入れ条件)

`integration-test/mod/src/main/rust/src/fields.rs` が中心です。実物の Minecraft では、継承したフィールドの読み書き、同名のメソッドとの衝突、`static final` をゲームテストで確認します。

| 条件 | 状況 |
|---|---|
| 18.1 instance / static、プリミティブ、String、オブジェクト、配列、`final`、null、衝突、隠蔽 | CI で確認 |
| 18.2 ID のキャッシュ、参照の寿命、例外 | CI で確認。10 万回の読み書きで参照が溜まらない |
| 18.2 複数スレッド | CI で確認。8 スレッドが同じクラスを同時に初めて使う |
| 18.2 ClassLoader | CI で確認。別のローダーで 2 回読み込み、使用後に解放される |
| 18.3 解析 (アクセス、static、final、volatile、ディスクリプター、継承) | 単体テストで確認。`metadata/classes.json` に出力 |
| 18.4 既存機能の互換性 | CI で確認。C++ の生成物は、照合用のハッシュ以外 v0.4 と同じ |

互換性の例外が 1 つあります。`static final` のオブジェクトを読む関数は、null でないと分からない場合に戻り値が `Option` になりました。

次の点は確認の範囲が限られます。

- Rust だけのプロジェクトは、Linux で手動で確認しました。
- `rust.targets` で別の OS や CPU 向けにビルドすることは確認していません。CI が実行するのは各ランナーの CPU 向けだけです。

- マッピングは合成した対応表でだけ確認しました。NeoForge 1.21.1 では対応表が不要です。
- クライアント側の起動と、実際に遊ぶ環境での長時間の動作は確認していません。
- IDE の同期時にタスクが動くことは、IDE 上では確認していません。

## 規模の実測

2 コアの Linux 環境での値です。

- 15,182 クラスを走査し 10,826 クラスを生成: 約 12 秒、ヒープ 1.5 GB 以内、ディスク約 270 MB。
- 公開ヘッダーが含むクラス数: 中央値 10、90 パーセンタイル 106、最大 275。最大のヘッダーの解析は約 6 秒、`Optional` のような小さなものは約 1 秒です。
- Rust: 45,733 クラスの生成は約 37 秒、497 MB。Mod の初回ビルドは約 5 秒、編集後は約 2 秒です。

## 設計書の未解決事項への回答

- **Jenny の大規模利用:** 生成自体は 5,725 クラスで約 7 秒です。ただし 1 クラスの問題で全体が止まるため、次のクラスは対象から外し、`metadata/problems.json` に理由を記録します: 参照先の型が欠けている、C++ で使えない名前がある、定数にエスケープが必要、static と通常のメソッドの引数が JNI 上で衝突する、実行時に名前が変わる。1 クラスに複数の注釈を付けると Jenny が無視する点も回避しています。
- **Jenny と JNI ランタイムの接続:** Jenny は `FindClass` を使います。`JNI_OnLoad` ではなく、Mod の native メソッド内で `jenny::initAllProxies(env)` を呼んでください。
- **NeoForge の実行時の名前空間:** NeoForge 1.20.2 以降は公式名と同じという前提で、対応表なしを既定にしています。
- **Mod の ClassLoader:** `NativeBridge.load` に渡したクラスのローダーを最優先で使います。追加は `NativeBridge.loader(...).classLoader(...)` です。
- **重複クラス:** 先に現れたものを使い、内容が異なる場合は出所とともに警告します。
- **Java 21 以降のクラスファイル:** ASM 9.7.1 が対応する Java 24 まで読めます。それより新しいクラスは警告して飛ばします。

## 制限

- C++ のラムダを Java の関数型インターフェースとして渡すことはできません。Java 側にクラスを用意してください。
- ジェネリックなメソッドの型引数は上限の型になります (`<T> T get()` は `JavaObject`)。必要なら `as<T>()` を使います。
- Java → C++ の native クラスは、戻り値として返せません。Java で `new` してください。テンプレートクラスにも対応していません。
- `close()` と、同じオブジェクトの別スレッドでの呼び出しは同時に行わないでください。
- 非公開メンバーも生成できますが、JNI はアクセス制御を確認しません。
- Rust の関数をマクロで生成した場合、走査器には見えません。属性付きの関数はソースに直接書いてください。
- フィールドを読んでから書くまでの間に、別のスレッドが書き換えることがあります。`volatile` の順序も保証しません。
- `final` フィールドを Rust から書く方法はありません。
- Rust のクロージャも Java の関数型インターフェースとして渡せません。
- C++ と Rust の間で直接オブジェクトを渡す機能はありません。Java を経由します。
- Windows では、展開したネイティブライブラリが一時フォルダーに残ります。

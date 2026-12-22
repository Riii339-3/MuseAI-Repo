# NativeBridge の設計と検証状況

設計書 v0.3.0-draft に対する実装の記録です。使い方は [README](../README.md) を参照してください。

## 構成

| ディレクトリ | 役割 |
|---|---|
| `gradle-plugin` | `compileClasspath` を取得し、生成器を別プロセスで実行する。Minecraft 固有の処理はない |
| `generator` | **Java → C++:** ASM で走査 → クラス DB → 除外・到達判定 → C++、メタデータ、CMake。**C++ → Java:** Clang AST → Java クラス、JNI 登録コード |
| `runtime` | C++ ヘッダーのみの JNI ランタイム。生成物と一緒に出力される |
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

設計書のタスク案のうち、`resolveNativeClasspath`、`resolveNativeMappings`、`scanNativeClasses`、`analyzeNativeReachability`、`generateNativeRuntime`、`configureNativeCmake` は `generateNativeBindings` の内部処理です。分けると、走査結果をタスク間で何度も書き出して読み直すことになります。プロキシの 2 つは、任意機能の `generateJennyProxies` に当たります。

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

## 検証状況

設計書 v0.3 の受け入れ条件に沿った結果です。「CI」は GitHub Actions の Windows、macOS、Linux すべてを指します。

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

次の点は確認の範囲が限られます。

- マッピングは合成した対応表でだけ確認しました。NeoForge 1.21.1 では対応表が不要です。
- クライアント側の起動と、実際に遊ぶ環境での長時間の動作は確認していません。
- IDE の同期時にタスクが動くことは、IDE 上では確認していません。

## 規模の実測

2 コアの Linux 環境での値です。

- 15,182 クラスを走査し 10,826 クラスを生成: 約 12 秒、ヒープ 1.5 GB 以内、ディスク約 270 MB。
- 公開ヘッダーが含むクラス数: 中央値 10、90 パーセンタイル 106、最大 275。最大のヘッダーの解析は約 6 秒、`Optional` のような小さなものは約 1 秒です。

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
- Windows では、展開したネイティブライブラリが一時フォルダーに残ります。

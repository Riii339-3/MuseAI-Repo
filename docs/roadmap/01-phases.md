# 実装フェーズと完了条件（提出物 13）

仕様書 §15 を、調査結果を反映して具体化する。**各フェーズに「開始条件」と「完了条件（検証可能）」を置く。**

---

## フェーズ全体像

```
Phase 0  調査・要件確定           ← 本資料。完了（U-17 も 2026-12-26 に解決）
   ↓ 承認: D-01, D-03, D-04, D-05, D-06, D-07, D-08, D-09
Phase 1  開発基盤                 ← 7 環境のビルドが通ることが出口
   ↓
Phase 2  VR・Tracking             ← 開始条件: U-17 の完了（IK/物理の移植対象特定）✅ 2026-12-26 に満たした
Phase 3  BEE・Avatar
Phase 4  Rendering
Phase 5  Networking
Phase 6  統合・最適化
```

---

## Phase 0：調査・要件確定（完了）

**成果物**: `docs/` 一式

**完了条件**
- [x] U-01〜U-20 の調査結果を記録（`phase0/05-open-questions.md`）
- [x] BEE のバイト単位仕様を確定（`reference/bee-format.md`）
- [x] 設計判断が必要な項目を明示（`decisions/README.md`）
- [x] 13 種類の提出物
- [x] **U-17（IK/物理の移植対象）は完了**（2026-12-26 / E2）→ [`phase0/06-u17-ik-physics.md`](../phase0/06-u17-ik-physics.md)。Phase 2 の開始条件を満たした

**意図的に確定させなかったこと**: 実装コード。仕様書 §17.4 に従う。

---

## Phase 1：開発基盤

**開始条件**: ~~D-01, D-03, D-07 の承認~~ → **すべて承認済み（2026-12-24）。着手可能。**

| # | 作業 | 完了条件 |
|---|---|---|
| 1.1 | 7 ノードのビルド骨組み | ✅ **完了**（2026-12-24）。7 ノードすべて jar 生成まで CI で確認（26.4.1-neoforge は**作らない**）。<br>依存バージョンは実測（`docs/reference/target-versions.md`） |
| 1.2 | `core` の骨組み | ✅ **完了**（2026-12-24）。`core/` を Java 17 でビルドし、`jdeps` で Minecraft / ローダーの参照が無いことを CI で検査 |
| 1.3 | `native` の骨組み | ✅ **完了**。4 ターゲットで `cargo build --release -p bmc-jni` 成功:<br>linux x86_64 / linux aarch64（クロス）/ windows x86_64 / macOS aarch64（2026-12-26 に公開リポジトリで再確認） |
| 1.4 | JNI 往復の最小実装 | ✅ **完了**（2026-12-24）。`libbmc_jni.so` をビルドし、Java から読み込んで ABI 1 を照合（CI で `tests=4 skipped=0`） |
| 1.5 | **BEE テストベクタの生成** | ✅ **完了**（`tests/vectors/` に 11 種、`verify_vectors.py` で 64 チェック通過）。<br>Rust 実装での再現が残 |
| 1.6 | BEE 復号の Native 実装 | ✅ **完了**（2026-12-24）。`native/crates/bmc-bee` に Rust 実装。<br>`native` ワークフローで 14 テスト緑（ベクタ 11 種の適合試験を含む）。<br>⚠ ベクタは自作（E2）であり、実 BEE での一致は未確認 |
| 1.7 | CI（pr-fast / pr-full） | 🚧 **実質完了**。名前は `pr-fast`/`pr-full` ではなく、`mod`（7 ノード）・`native`（4 ターゲット + jar ロード）・`core`（JUnit 9 件 + jdeps）・`BEE vectors` の 4 ワークフローで回している。<br>残り: PR 用の軽量ジョブ分離（今は push で全部走る） |
| 1.8 | GameTest の骨組み | ✅ **完了**（2026-12-26）。Fabric 1.21.1 / NeoForge 1.21.1 / Forge 1.20.1 / **Fabric 26.1.2** で、同じ検証内容の GameTest 2 件が CI で実行され成功。<br>**残り（26.x）**: NeoForge 26.1.2 と 26.4.1 は未対応（26.1 で GameTest がレジストリ方式へ作り替えられ、注釈では登録できない。下記参照） |
| 1.9 | Client Smoke Test | ✅ **完了**（2026-12-26）。GitHub ランナー上で Xvfb + ソフトウェア OpenGL を使い、Fabric 1.21.1 のクライアントが起動して描画準備（LWJGL 初期化・テクスチャアトラス生成）まで到達し、mod がロードされ、クラッシュレポートが出ないことを CI で確認 |
| 1.10 | ネイティブの jar 同梱 | ✅ **完了**（2026-12-26）。jar 内 `basismc/native/<os>-<arch>/` に同梱し、**jar から取り出して実際にロード**（ABI=1）。手動実行時は 4 種、通常 push では Linux 2 種を検証 |

### 1.10 の証跡（jar 同梱とロード）

`native` ワークフローの `jar-bundle` ジョブ（4 ターゲットの matrix が artifact で集約）。

1. `core` の `bundleNative` が `native/dist/<target>/` を `basismc/native/<os>-<arch>/` として生成
2. `sourceSets.main.resources` に登録 → `processResources` 経由で jar に入る
3. jar の中身を python3 の `zipfile` で検査（`unzip` の有無に依存しない）
4. **jar を classpath にして `tests/jni/BundledNativeProbe.java` を実行**し、
   `NativeBridge` が jar 内のライブラリを一時ファイルへ展開して `System.load`、ABI=1 を確認

実測（2026-12-26）:

| 実行 | jar 内のネイティブ | ロード結果 |
|---|---|---|
| push（Linux 2 ターゲット） | `linux-x86_64` / `linux-aarch64` | `platform: linux-x86_64 ABI=1` |
| `workflow_dispatch`（4 ターゲット） | 上記 + `windows-x86_64` / `macos-aarch64` | 同上（Linux 側で実ロード） |

**限界**: 実ロードを確認したのは Linux x86_64 のみ（ランナーの都合）。
Windows / macOS は「ビルドが通り jar に入る」ところまで。各 OS での実ロードは
1.9（Client Smoke）以降で確認する。

### CI が捕まえた不具合（この期間に修正）

1. `platformKey("Darwin", ...)` が `"Darwin"` に `"win"` を含むため **macOS を Windows と誤判定**
   → macOS 判定を先に。テストが無ければ実行時に壊れていた。
2. jar への同梱が `from(dir)` では `basismc/native/` の下に入らず **0 件**
   → `sourceSets.main.resources` に登録する方式へ変更。
3. 確認ステップの作業ディレクトリの取り違えで、検査スクリプトのパスが存在せず **常に 0 件判定**
   → パスを修正（`../.github` → `.github`）。
4. `withSourcesJar()` の `sourcesJar` は main のリソースも入力に含むため、
   `sourceSets.main.resources` に足しただけでは **`bundleNative` の出力を依存宣言なしに使っている**
   と Gradle 9 に弾かれ `sourcesJar FAILED`
   （`uses this output of task ':bundleNative' without declaring an explicit or implicit dependency`）
   → ソース jar から `basismc/native/**` を除外し、`dependsOn 'bundleNative'` も明示。
   これが `core` ワークフロー単体が落ちていた原因（`native` は緑なので環境差に見えていた）。
10. ワークフローの `run:` に `${{tests}}` と書いてしまい、GitHub が**式**として解釈して
    **0 ジョブのまま即失敗**（原因が画面に出ないので厄介）。シェル変数は `$tests`。
11. `set -e` の下で `[ ... ] && next` を最後の文に書くと、条件が偽のときに**無言で step が落ちる**。
    `if` で書く（ビルドの再試行ループと、レポート件数の判定で 2 回踏んだ）。
12. 並列ジョブで同じ依存を取りに行くと Maven Central / maven.neoforged.net が **429** を返す。
    クライアント試験は `max-parallel: 1`、ビルドは 3 回まで再試行にして解決。
5. NeoForge はテンプレート名を**クラス名で前置**する（`basismc:basismcneoforgegametest.basismc:empty`
   という不正な名前で `ResourceLocationException`）→ `@PrefixGameTestTemplate(false)` を追加。
6. Forge 47.4.32 の `@GameTestHolder` に `namespace()` が**無い**（`cannot find symbol: method namespace()`）
   → そのバージョンで使える指定（`value()`）に変更。上流の最新ブランチのコードだけを見ると誤る。
7. Forge 47.4.32 はテンプレート名を**必ず前置**し、`:` を含めても止まらない
   → 実測した名前（`basismcforgegametest.empty`）にファイル名を合わせた。
8. Forge 1.20.1 のデータパックは `data/<ns>/**structures**/`（複数形）。
   1.21 以降は `structure`（単数）。1.20.1 用を単数で置いていて構造物が見つからなかった。
9. Forge 1.20.1 は `pack.mcmeta` が無いと mod のデータパックが読まれない
   （`Missing metadata in pack mod:basismc`）。1.21 以降は無くても動くため差が出る。

### CI 全緑の確認（2026-12-26, `15f527a`）

| ワークフロー | 結果 | 主な中身 |
|---|---|---|
| `core` | ✅ success | `tests=9 skipped=0 failures/errors=0`、jdeps「Minecraft / ローダー非依存」 |
| `native` | ✅ success（5 ジョブ） | 4 ターゲットのビルド + `jar 同梱とロード試験`（Linux x86_64 で実ロード） |
| `mod` | ✅ success（直近の実行） | 7 ノードのビルド（`mc/tree-*` は `core` を参照しないため今回の修正の影響なし） |
| `BEE vectors` | ✅ success | 合成ベクタ 11 件 |

### 1.8 の証跡（GameTest：3 ローダー）

| ローダー | ノード | 実行タスク | 結果 |
|---|---|---|---|
| Fabric | 1.21.1 | `:fabric:1.21.1:runGameTest` | 2 件成功（Fabric API のレポート XML で件数まで確認） |
| NeoForge | 1.21.1 | `:neoforge:1.21.1:runGameTestServer` | `All 2 required tests passed :)` |
| Forge | 1.20.1 | `:forge:1.20.1:runGameTestServer` | `All 2 required tests passed :)` |

実測（`mod` ワークフロー run `51914031087`、2026-12-26）: tree-main は Fabric `tests=2` と
NeoForge `passed=2`、tree-legacy は Forge `passed=2`。いずれも `2 GAME TESTS COMPLETE`。

検証内容は 3 ローダーで同一（`BasisMCMod.isInitialized()` と `MOD_ID` / `MINECRAFT_VERSION`）。
`mod` ワークフローは `All N required tests passed` の N が 2 未満なら失敗にする
（「実行されていない」を成功とみなさない）。

**仕組み**: Architectury Loom には (Neo)Forge 用の `gameTestServer` run が無い
（`:neoforge:1.21.1:tasks --all` で `runClient` / `runServer` / `runClientRenderDoc` のみと確認）。
そこで通常の server run に `neoforge.gameTestServer` / `forge.gameTestServer` を渡す。
これは `net.minecraft.server.Main` のローダーパッチが読むフラグで、GameTestServer として起動し
終了コードで結果を返す（上流のパッチを実際に確認した）。

**テンプレート**: 構造物は自前で同梱する（Fabric の `EMPTY_STRUCTURE` に相当するものが
(Neo)Forge に無い）。`tools/nbt/gen_empty_structure.py` が 1x1x1 の空 NBT を作る（検算付き）。

| ローダー | テンプレート名 | ファイル |
|---|---|---|
| NeoForge | `basismc:empty` | `data/basismc/structure/empty.nbt`（`@PrefixGameTestTemplate(false)` で前置を切る） |
| Forge 1.20.1 | `basismc:basismcforgegametest.empty` | `data/basismc/structures/basismcforgegametest.empty.nbt`（クラス名前置を止められない） |

### 26.x の GameTest（実測で分かったこと）

| 対象 | 結果 | 根拠 |
|---|---|---|
| Fabric 26.1.2（tree-main） | ✅ 2 件成功 | レポート 3 testcase（自前 2 + バニラ `always_pass`）、ログに `GameTest: BasisMC (26.1.2)` と `2 GAME TESTS COMPLETE` |
| Fabric 26.4.1（tree-2641） | ❌ 登録されない（**取り下げた**） | レポートが `minecraft:always_pass` のみ、ログ `All 1 required tests passed`。26.1.2 と同じ注釈方式では拾われないため、tree-2641 の GameTest は追加しない判断にした |
| NeoForge 26.1.2 | ❌ 未実装 | `net.neoforged.neoforge.gametest` に `GameTestHolder` が無い（`GameTestHooks` と `BlockPosValueConverter` のみ）。`@GameTest` 注釈自体が消え、`FunctionGameTestInstance` / `RegisterGameTestsEvent` / `TestEnvironmentDefinition` による**レジストリ方式**へ移行 |

**次の一手（26.x の GameTest をやるなら）**: `RegisterGameTestsEvent` で
`TestEnvironmentDefinition` と `GameTestInstance` を登録する。`@GameTest` の代替として
`FunctionGameTestInstance(ResourceKey<Consumer<GameTestHelper>>, TestData<Holder<TestEnvironmentDefinition<?>>>)`
を使う必要があり、テスト関数をどのレジストリへ入れるかの設計から決めることになる。
1.21.x の「注釈を付ければ走る」とは別物なので、**Phase 1 の出口条件には含めない**判断にした。


### 1.9 の証跡（クライアント起動試験）

`mod` ワークフローの `client-smoke` ジョブ（run `51915097102`）。

1. `xvfb-run`（1280x720x24）＋ `LIBGL_ALWAYS_SOFTWARE=1` で GUI 無しランナーに画面を作る
2. `./gradlew :fabric:1.21.1:runClient` を `setsid` で起動
3. **目印のログ**（`Backend library: LWJGL version` / テクスチャアトラス生成 / `Sound engine started`）が
   出るまで最大 550 秒待つ
4. 目印が出たらプロセスグループごと停止し、次を確認して成功とする
   - 目印に到達したこと（**未到達は失敗**。起動していないのを成功とみなさない）
   - `run-client/crash-reports/*.txt` が出ていないこと
   - `BasisMC を初期化しました（loader=fabric` がログにあること（描画だけ進んで mod が無い状態を防ぐ）

実測ログ（2026-12-26）:

| ローダー | LWJGL | アトラス生成 |
|---|---|---|
| Fabric 1.21.1 | 3.3.3-snapshot | `Created: 1024x512x4 ...blocks.png-atlas` |
| NeoForge 1.21.1 | 3.3.3+5 | 同上 |
| Forge 1.20.1 | 3.3.2+13 | 同上 |

**運用上の注意**: 3 ローダーを並列ジョブにすると、同じ依存を同時に取りに行って
Maven Central が **429 Too Many Requests** を返す（実際に Fabric 側がこれで落ちた）。
`client-smoke` は 1 ジョブ内の `max-parallel: 1` マトリクスにして直列化してある。

**限界**: 「クライアントが立ち上がり描画準備まで進む」ことの確認であって、ワールドに入っての
描画・VR・入力の検証ではない。目印が出た時点で止めるので、メインメニューまで到達したことの
厳密な確認でもない（`Sound engine started` は通常メニュー直前で出る）。Fabric 1.21.1 のみ。

### 1.3 の証跡

`native` ワークフローの `release-targets` ジョブ（マトリクス、`fail-fast: false`）。
成果物のサイズまで確認している（`::notice` に出力）。

| ターゲット | ランナー | 成果物 |
|---|---|---|
| `x86_64-unknown-linux-gnu` | ubuntu | `libbmc_jni.so` |
| `aarch64-unknown-linux-gnu` | ubuntu（`gcc-aarch64-linux-gnu` でクロス） | `libbmc_jni.so` |
| `x86_64-pc-windows-msvc` | windows | `bmc_jni.dll` |
| `aarch64-apple-darwin` | macOS | `libbmc_jni.dylib` |

**限界**: 「ビルドが通る」ことだけを確認している。各プラットフォームで **実際に Java から
読み込めるか**は Linux x86_64 でしか確認していない（`core` ワークフロー）。他 3 ターゲットの
ロード試験は 1.10（jar 同梱）で行う。

### 1.2 / 1.4 の証跡

- `core` ワークフロー（`.github/workflows/core.yml`）:
  1. `cargo build --release -p bmc-jni` で `libbmc_jni.so` を作る
  2. Java から `System.load` して **実際に JNI を呼ぶ**（`NativeBridge.bmcAbiVersion()`）
  3. ABI バージョンが Java 側の期待値（1）と一致することを assert
  4. `jdeps` で `core` の jar が Minecraft / ローダーのクラスを参照していないことを検査
  5. Java と Rust の**公開文言が一致**していることを検査
  6. テストは **4 件以上・スキップ 0 件**を要求（未実行・スキップを成功とみなさない）
- 結果: `tests=4 skipped=0 failures/errors=0`

**限界**: 確認したのは「ABI バージョンの往復」だけ。実データを跨ぐ呼び出し（BEE の復号を
Java から叩く等）はまだ無い。JNI の往復コストやスレッド安全性の検証もこれから。

### 1.8 の証跡（Fabric 側の詳細）

- CI は `:fabric:1.21.1:runGameTest` を実行し、`-Dfabric-api.gametest` でテストを走らせる。
- 成功条件: レポート `build/gametest-report.xml` が存在し、**tests が 1 件以上**、`<failure>`/`<error>` が無い、
  かつログに初期化の記録がある。**レポートが無い / 0 件なら失敗**として扱う。
- 実際のログ（2026-12-24）:
  ```
  (basismc) BasisMC を初期化しました（loader=fabric, Minecraft 1.21.1）
  (FabricGameTestHelper) Starting test server
  (basismc) GameTest: BasisMC (1.21.1)
  ```
- **Fabric API のゲームテスト API は 26.1 で変わっている**（1.21.x は `FabricGameTest` を implements、
  26.1〜 は `net.fabricmc.fabric.api.gametest.v1.GameTest` 注釈のみ）。Stonecutter の条件で吸収し、
  検証内容は `GameTestChecks` に集約して**全バージョンで同一**にしてある。

### 1.1 / 1.7 の証跡

- `mod` ワークフロー（`.github/workflows/mod.yml`）: `tree-main` / `tree-legacy` / `tree-2641` の 3 ジョブ。
  - `tree-main`: 1.21.1 と 26.1.2 の × fabric + neoforge（Java 21 / 25）
  - `tree-legacy`: 1.20.1 の × fabric + forge（Gradle 実行は Java 21、コンパイルは 17）
  - `tree-2641`: 26.4.1 の fabric のみ
- 各ジョブは **jar の生成物が揃っていること**を確認してから成功とする（ビルドだけでは通さない）。
- **限界**: 起動試験は 1.8 の GameTest（3 ローダー）と 1.9 のクライアント起動（Fabric 1.21.1）まで。
  26.x 系の GameTest と、NeoForge / Forge のクライアント起動は未対応。

**出口条件**: 上記 1.1〜1.10 が CI 上で緑。**VR・描画・ネットワークは未実装でよい。**

**現状（2026-12-26）**: 1.1〜1.10 はすべて実装済みで CI も緑（`mod` / `core` / `native` / `BEE vectors`）。
残っているのは**網羅の不足**で、以下は未検証のまま（Phase 1 の出口としては許容し、記録として残す）。

- GameTest は 1.21.x（Fabric / NeoForge）と 1.20.1（Forge）のみ。26.1.2 / 26.4.1 は未対応
- クライアント起動試験は Fabric 1.21.1 のみ（NeoForge / Forge / 26.x は未実施）
- ネイティブの実ロードは Linux x86_64 のみ（他 3 ターゲットは jar 同梱まで）

**26.4.1 NeoForge は本フェーズでも以降のフェーズでも実装しない**（D-07）。
将来追加する際の手順は `03-stonecutter.md` §8 に記録済み。

> 1.5 と 1.6 が最重要。ここが通らなければ以降の全てが成立しない。

### 1.6 の証跡と限界

- 実行環境: GitHub Actions `native` ワークフロー（`cargo build` / `cargo test` / `cargo clippy` / `forbid(unsafe_code)` 検査）。
  サンドボックスは crates.io へ到達できないため、ローカルビルドは行っていない。
- 適合対象: `tests/vectors/` の 11 ベクタ（陽性 4・陰性 7）。エラー分類・公開文言の一様性・
  分割復号の等価性・ディスクキャッシュ往復・`Generic` フォールバック・鍵グラント復号を検証。
- **限界**: ベクタは `tools/bee-ref` で生成した自作データであり、Basis 本体での動作は確認していない（E2）。
  実 BEE での確認は、秘匿要件（`docs/policy/secret-handling.md`）を満たす範囲で別途行う。
  **暗号実装の外部監査は受けていない。**

---

## Phase 2 — 状態（2026-12-26 更新）

- **P2-5 完了**: JNI バッファ境界、`AnimRuntime`（90 Hz 固定刻み）、骨格の役割対応、一括転送（ダイレクト
  `ByteBuffer` + `jni` クレート）。1 フレームの JNI 呼び出しは 10 回未満を CI が表明（`JniCallBudgetTest`）。
- **クライアント配線は 7 ノード完了**（1.20.1 Forge/Fabric、1.21.1 Fabric/NeoForge、26.1.2 Fabric/NeoForge、26.4.1 Fabric）。
  起動試験 4 本（1.20.1 Fabric/Forge、1.21.1 Fabric/NeoForge）が green。
- **描画（部位の分割）は 3 ノード完了**: `SplitHumanoidMesh`（`HumanoidSplit` の表から生成）・
  `SplitPlayerModel`・`PlayerRendererMixin`（モデル差し替え）・`SplitModelPose`（四元数→オイラー）・
  肘への反映（目標があるときだけ）。
- 未了: 26.1 以降の描画（`PlayerRenderer` の場所が変わる／延期指示）、描画の目視確認、IK 目標の実入力（Phase 3）。

## Phase 2：VR・Tracking

**開始条件**:
- ~~U-17 の完了~~ ✅ **完了（2026-12-26）**: [`phase0/06-u17-ik-physics.md`](../phase0/06-u17-ik-physics.md)
- D-05（VR 連携の配置）の承認
- D-06（VR 表示スコープ）の承認

| # | 作業 | 完了条件 |
|---|---|---|
| 2.1 | `TrackingFrame` の実装 | 単体テストで座標変換の往復が一致 |
| 2.2 | OpenXR バックエンド | HMD + コントローラのポーズが取れる（実機） |
| 2.3 | OpenVR バックエンド | 同上（SteamVR） |
| 2.4 | VMC/OSC バックエンド | SlimeVR の FBT が取れる（実機） |
| 2.5 | 座標系の統一 | MC yaw/pitch 変換の単体テスト。実機で「前を向く」 |
| 2.6 | 欠損補完 | トラッカーを外しても破綻しない |
| 2.7 | IK（Basis 準拠） | 実機で自然な姿勢。**Basis との比較記録**を残す |
| 2.8 | 手指 | コントローラ入力からの推定。ハンドトラッキングがあれば優先 |
| 2.9 | `bmc-anim` 骨格・固定刻み（U-17 の P2-1） | ✅ **完了（2026-12-26）**: `native/crates/bmc-anim/src/pose.rs`。親インデックス骨格・FK・90Hz 固定刻み。CI（native.yml）で 12 テスト green |
| 2.10 | 脊椎・腕・脚の IK 移植（P2-2/P2-3） | ✅ **完了**: `spine.rs` / `leg.rs` / `shoulder.rs` / `arm.rs`（計 51 テスト）。フレーム計画と体格フィットも完了（`plan.rs` / `fit.rs`、25 テスト） |
| 2.11 | 揺れ物理の移植（P2-4） | ✅ **完了**: `jiggle/{params,collider,sim}.rs`（計 23 テスト）。Verlet・拘束・球/カプセル/平面衝突・substeps・風。掴みと広域マップは移植しない（線形走査で代替） |

### P2-5（Java アダプタ + JNI バッファ）の現状

`bmc-anim` の公開 API（脚 IK・揺れ・脊椎・腕・フレーム計画・体格フィット）は全て Java から
呼べる（`core/.../nativebridge/AnimBridge.java`、`native/crates/bmc-jni/src/anim.rs`）。
脚 IK は Native 確保バッファ + `long` ハンドル、それ以外は**状態を Native に持つセッション**
（`JiggleRig` / `SpineRig` / `ArmRig` / `PlanRig` / `FitRig`）。エラーはコード。
毎フレーム駆動の骨格は `core/.../anim/AnimRuntime.java` に入れた（90 Hz 固定刻み・最大 4 ステップ、
計画 → 左右の腕 → 脊椎 → 揺れの順）。骨格の受け皿（`BoneSlot` / `AnimSkeleton` / `SkeletonBinding`）も入れた。
残りは**一括転送**（呼び出し回数）と**クライアント tick への配線**。
配線には判断が要り、**部位を分割する方針（A）で決定**（2026-12-26）。バニラの `PlayerModel` は
6 部位しか持たず前腕・すね・足が無いので、`PlayerModel` を組み替える（Phase 2.7 の本題）。
分割の計算は `core/.../anim/PartSplit.java`、人の形の数値表は `HumanoidSplit` に置いた（MC 非依存）。
毎フレームの駆動は `FrameClock`（`dt` の上限 0.25 秒）と `ClientAnimLoop`（例外でクライアントを落とさない）。
`core` は合成ビルド（`includeBuild`）でノードから参照する。**1.20.1 Forge・1.21.1 Fabric/NeoForge・26.1.2/26.4.1 Fabric はクライアント tick まで配線済み**（クライアント起動試験で毎フレーム駆動を確認）。
描画は 1.20.1 で `SplitHumanoidMesh` + `SplitPlayerModel` + モデル差し替えの Mixin まで入った（ビルド緑）。
`BoneSlot` の割り当ても入った（`SplitModelPose`・四元数→オイラー）。1.20.1 Fabric のクライアント起動試験を追加し、
差し替えを入れた状態で起動することを確認。IK の目標（`IkTargets`・重みつき）と `ClientAnimLoop.setTargets` まで入り、目標へ手が寄ることを core のテストで確認。
描画への反映も 1.20.1・1.21.1 Fabric・1.21.1 NeoForge で有効化（目標があるときだけ肘へ当てる）。
残りは目標を作る実際の入力（VR・アバター）と見た目の確認、他ノードへの展開。
（[`architecture/02-java-native-bridge.md`](../architecture/02-java-native-bridge.md) §10）。
**毎フレームの一括転送・脊椎/腕/揺れのアダプタ・クライアントの駆動は未接続**
（[`architecture/02-java-native-bridge.md`](../architecture/02-java-native-bridge.md) §10）。

**出口条件**: HMD + コントローラ + FBT で、アバターが自然に動く（VR 表示は不要）。
**仕様書 §8.5 の「独自の簡易 IK で代用しない」を守るため、2.7 は U-17 の結果に厳密に従う。**
移植の詳細（対象ファイル・定数・ライセンス・証跡の上げ方）は [`phase0/06-u17-ik-physics.md`](../phase0/06-u17-ik-physics.md)。

---

## Phase 3：BEE・Avatar

**開始条件**: D-01（Section 方式）, D-02（生成ツール）の承認

| # | 作業 | 完了条件 |
|---|---|---|
| 3.1 | BEE 取得（Range / 再検証） | 実ホストから取得できる。206 前提・200 は失敗 |
| 3.2 | Connector パース | 全フィールドを DTO 化。不正入力で落ちない（fuzz） |
| 3.3 | Section 選択・復号 | Platform 選択規則が単体テストで固定 |
| 3.4 | 整合性検証 | CRC + SHA-256。改ざんで拒否 |
| 3.5 | 暗号化キャッシュ | 平文をディスクに書かないことをテストで確認 |
| 3.6 | 鍵グラント | パスワード方式と両対応 |
| 3.7 | アセットのロード | GLB → Minecraft のメッシュ／ボーンへ変換 |
| 3.8 | アンロード | 参照カウントで解放。リーク検査 |
| 3.9 | ライセンス情報 UI | 作者・ライセンス・タグを表示（D-09 準拠） |

**出口条件**: 実際の BEE からアバターが読み込まれ、表示され、解放される。
**「実際の BEE」を 1 つでも入手できることが前提**（U-04 の残課題）。

### Phase 3 の追加要件（利用者指示 2026-12-29）

| # | 要件 | 状態 |
|---|---|---|
| 3.10 | アバターの入力は **絶対パス** または **https の raw ダウンロードリンク** の 2 種 | ✅ `AvatarSource`（検証）・`AvatarLoader`（取得・上限 64 MiB・時間制限）・`AvatarRuntime`（背景読込）。CI 起動試験で『アバター読込の自己診断: OK』 |
| 3.11 | **プレイ中にモデルを変えられる**（再起動不要） | ✅ 1.21.1 Fabric。設定画面の「適用」で読み込み直し（後勝ち）。表示モードは毎フレーム切替。目視確認は人手 |
| 3.12 | 全設定を **GUI** から行える（入力元・切り替え・表示の on/off） | ✅ 1.21.1 Fabric。キー K（`BasisSettingsScreen`）。保存先 `config/basismc-client.properties`。NeoForge 側は未 |
| 3.13 | **Generic（glTF）Section の GLB を読む**（D-11） | ✅ `GlbModel` + `primitive()`（POSITION/NORMAL/TEXCOORD_0/indices、三角形のみ）。実 BEE で CI `bee` が OK（2026-12-29, 結果コードのみ）。Generic 無しは NG（確定） |
| 3.14 | **後続バージョンも動作させる**（D-10）。1.21.1 Fabric が最初。残りは後で必ず対応する | 未着手（対象は `target-versions.md` のとおり） |
| 3.15 | 検査・テストは GameTest / ClientSmoke で自動化する。目視が要るのは見た目の確認だけ | GameTest は 3 ローダーに既存。アバター用の試験は未追加 |

**描画の方式（利用者指示 2026-12-29）**: プレイヤーモデルの代わりに GLB メッシュを描く。読み込み済みのときはバニラの形を描かない。
読込中・失敗時は分割モデル（バニラと同じ形）。頂点は読み込み時に配列化し、毎フレームは書き出すだけ（アロケーション無し）。
テクスチャ（BEE 内の画像）は未接続で、読み込み済みの表示は白一色。向き・見た目は人手で確認する。

**未了**: NeoForge 1.21.1 は既存のプレイヤー差し替えのみで、アバター描画・設定画面は未実装。1.20.1 も未着手（D-10: 後続も必ず動かす）。

**方針**: 検体（実 BEE）は記録・保存しない（`policy/secret-handling.md` §5）。
出力は結果コードのみ。後続バージョンを「未対応」のまま残さない。

---

## Phase 4：Rendering

**開始条件**: D-04（描画方式）の承認

| # | 作業 | 完了条件 |
|---|---|---|
| 4.1 | Entity 描画への統合 | アバターがワールドに正しく前後関係で出る |
| 4.2 | バージョン別 Adapter | 7 環境で同じ見た目 |
| 4.3 | 半透明・深度（26.2+ の反転深度） | Z-fighting なし |
| 4.4 | シャドウ | エンティティ影が出る |
| 4.5 | Iris 互換 | 代表的な Shader Pack で破綻しない（パックごとに記録） |
| 4.6 | Oculus 互換（1.20.1 Forge） | 同上 |
| 4.7 | スキニングの最適化 | 計測値（1 体あたりの描画コスト）を記録 |
| 4.8 | （任意）VR 表示 | D-06 の決定に従う |

**出口条件**: Iris 有無の両方で表示が成立。**Shader Pack ごとの検証表**を残す（§9.4）。

---

## Phase 5：Networking

**開始条件**: D-08 の承認

| # | 作業 | 完了条件 |
|---|---|---|
| 5.1 | Capability Negotiation | hello/welcome。未知 feature を無視 |
| 5.2 | Client Only | **Mod ペイロードを 1 バイトも送らない**ことをテストで証明 |
| 5.3 | Server Only | Vanilla クライアントをキックしない |
| 5.4 | Client + Server | 姿勢同期（20 Hz, 距離減衰） |
| 5.5 | セキュリティ要件 | §10.6 の全項目に対するテスト |
| 5.6 | 鍵配布（任意） | サーバー経由の鍵グラント |
| 5.7 | B-Net（任意） | UDP 経路。必要になった場合のみ |

**出口条件**: 3 モードすべてが、Vanilla クライアントを排除せずに動作する。

---

## Phase 6：統合・最適化

| # | 作業 | 完了条件 |
|---|---|---|
| 6.1 | 7 環境の統合テスト | 機能マトリクス（`04-commonization.md` §5）が全項目 ✓ |
| 6.2 | VR 環境検証 | Quest3 / PCVR / SlimeVR で実機確認 |
| 6.3 | BEE 相互運用 | Basis が作った BEE を読める／Basis が読める BEE を書ける |
| 6.4 | ライセンス保護検証 | 平文が残らないこと、ログに秘密が出ないことをテスト |
| 6.5 | Shader Pack 互換表 | 主要パックでの結果を文書化 |
| 6.6 | パフォーマンス測定 | 数値目標（`02-java-native-bridge.md` §7）を達成 |
| 6.7 | リリース準備 | 未実行テストの明示、既知の制限の文書化 |

---

## クリティカルパスとリスク

```
U-17 (IK/物理の特定)
   │  ← ここが遅れると Phase 2 が止まる
   ▼
Phase 2 ──► Phase 4 (描画)
                │  ← D-04/D-06 の決定が遅れると設計が固まらない
                ▼
            Phase 6
```

| リスク | 影響 | 緩和 |
|---|---|---|
| U-17 が解決しない | IK が「独自簡易実装」になり仕様違反 | ✅ 解決済み（2026-12-26）。移植対象は `bmc-anim` の 3 ファイル + jiggle |
| 実 BEE が入手できない | 相互運用が検証できない | 自前ベクタで代替し、**その限界を明記** |
| 26.x の API 変動が速い | ビルドが壊れ続ける | 26.4.1 を「追随目標」、26.1.2 を「安定目標」として扱う |
| NeoForge 26.4.1 がベータ | 破壊的変更 | **D-07 で対象外と決定**。26.3 フォールバックもしない |
| 26.4.1 NeoForge 利用者の取り残し | 対応漏れと誤認される | README・リリースノートで**未対応を明示**。将来実装の手順を `03-stonecutter.md` §8 に記録 |
| VR 表示のスコープ肥大 | 他機能の遅延 | D-06 で明確に線引き |

---

## 仕様書との差分（承認済み）

| 仕様書 | 本計画 | 理由 |
|---|---|---|
| §9.1「VR描画」を Rendering の要件に含む | VR-2（自前ステレオ描画）は別プロジェクト相当と位置づけ | Vulkan 化・Iris・7 環境との同時成立が非現実的（D-06） |
| §10.1「ネットワークを忠実に再現」 | M-Net を主、B-Net を任意 | Vanilla 共存（§10.4）と両立させるため |
| §4.4「機能差を作らない」 | 適用範囲は**ユーザー側 + BasisMC 独自 API**。制約による差分のみ許容（`04-commonization.md` §5） | D-08（利用者による定義） |
| §10.4 3 モード | 変更なし | — |
| BasisVR への忠実性 | Minecraft に重大な影響を与える場合のみ Minecraft 側を優先。**逸脱は調査完了が前提**（`policy/basis-fidelity.md`） | D-08（利用者による条件） |

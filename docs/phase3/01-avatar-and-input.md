# Phase 3（BEE・Avatar）設計と作業分割

- 対象: アバター（BEE）の読み込み・骨格対応・描画、および IK 目標の供給元（VR・アバター入力）
- 前提: Phase 0 の BEE 仕様 [`reference/bee-format.md`](../reference/bee-format.md)、
  Phase 2 の `core`（`AnimRuntime` / `SkeletonDriver` / `SkeletonBinding` / `IkTargets` / `HumanoidSplit`）
- 優先順位（2026-12-26 の指示）: **1.21.1 を最優先**で完成させ、同じ基盤で 1.20.1 / 26.1.2 / 26.4.1 も動かす

---

## 1. 出口条件

1. **BEE を読める**: 実在の `.bee` を開いて、骨格・メッシュ・テクスチャの一覧を取り出せる。
   壊れた入力・非対応形式は `破損または非対応の BEE です。` の 1 文で拒否し、**例外を投げない**。
2. **骨格に載る**: アバターのボーンを `BoneSlot`（20 役割）へ割り当て、`AnimSkeleton`（最大 64 本）へ
   毎フレーム書ける。割り当てられない役割は `-1` のままで、その部位の IK は無効になる。
3. **描画できる**: プレイヤーのモデルの代わりにアバターを描ける（1.21.1 を先行）。
   パーツ分割（`HumanoidSplit`）は**バニラのプレイヤー**用で、アバターは自分の骨格を持つため使わない。
4. **入力が入る**: `IkTargets` へ目標を供給する経路（VR バックエンド or デバッグ入力）が 1 本通る。

---

## 2. 構成（レイヤと置き場所）

| 層 | 置き場所 | 責務 |
| --- | --- | --- |
| BEE 読み込み | `core`（MC 非依存） | ヘッダ検証・Section 列挙・サイズ上限・復号は**持たない**（Phase 5 の配信で扱う） |
| アバター記述 | `core` | ボーン（親 index・レスト姿勢）・メッシュ（箱/プリミティブ）・テクスチャ参照・`BoneSlot` 対応表 |
| 骨格変換 | `core` | アバター骨格 ⇄ `AnimSkeleton`（毎フレームの詰め替え） |
| 描画 | ノード側 `client` | `ModelPart` への変換・テクスチャ取得・差し替え（Mixin） |
| 入力 | ノード側 or `core` | `IkTargets` の供給。VR は Phase 2 の TrackingFrame と接続 |

**原則**: BEE のバイト解釈は `core` に閉じる（ローダーにも Minecraft にも依存させない）。
Minecraft の型はノード側だけに置く。これで 1.21.1 で作ったものを 1.20.1 / 26.x へ写せる。

---

## 3. 作業分割

| ID | 作業 | 完了条件 | 検証 |
| --- | --- | --- | --- |
| P3-1 | BEE リーダ（ヘッダ・Section・上限） | 実在ファイルの一覧が取れる。壊れた入力を拒否 | ✅ **完了（2026-12-26）**: `BeeLayout`（レイアウト・上限・範囲）、`BeeBlock`（salt/IV/暗号文の外枠）、`Json`（依存ゼロの厳格な小さなパーサ）、`BeeConnector`（Section 表・MetaData・プラットフォーム選択）。core のテスト 88 件 |
| P3-2 | アバター記述モデル | ✅ **完了**: `avatar/AvatarRig.java`（骨格）＋ `avatar/AvatarModel.java`（箱・テクスチャ参照・上限・検証） | core 単体テスト |
| P3-3 | `BoneSlot` 対応付け | ✅ **完了**: `AvatarRig.bind(名前→役割)`。未対応は `-1` のまま（テストで固定） | core 単体テスト |
| P3-4 | 骨格詰め替え | ✅ **完了（レスト姿勢）**: `AvatarRig.writeRest(AnimSkeleton)`。毎フレームの差分適用は運用側で行う | core 単体テスト |
| P3-5 | アバター描画（1.21.1） | ✅ **完了（1.21.1 Fabric）**: `client/AvatarMeshBuilder`（骨を親子に並べ、箱を骨へ付ける）。起動時に焼いて自己診断を出す | クライアント起動試験で `アバター描画の自己診断: OK` を検査 |
| P3-6 | プレイヤーへの適用 | ✅ **完了（切り替えの骨組み）**: `-Dbasismc.display=vanilla\|split\|avatar`（既定 `split`）。`vanilla` は Mixin が何もしない＝完全バニラ。`avatar` は現状 split と同じモデル（BEE 由来の見た目は後続） | core の 3 テスト＋起動試験で `BasisMC 表示モード: …` を検査 |
| P3-7 | 入力（デバッグ） | ✅ **完了（目標生成まで）**: `anim/DebugTargets`（ティック → 手の目標、左右逆位相、1 周期 80 ティック、決定的）。起動時に `BasisMC 入力の自己診断: OK（左手 x=… → …）` を出して CI で検査。**配線済み**: `-Dbasismc.input=debug` で毎フレーム `DebugTargets` → `ClientAnimLoop.setTargets`（1.21.1 Fabric）。起動時に 3 回まわして `BasisMC 駆動の自己診断: OK（状態=RUNNING または NATIVE_UNAVAILABLE）` を検査。姿勢への反映はネイティブ求解が要る（CI には同梱が無い） | core 3 テスト＋起動試験（`expect_drive`） |
| P3-8 | 他ノード展開 | ✅ **完了（1.20.1 Fabric / 1.21.1 NeoForge）**: `AvatarMeshBuilder`・表示モード・アバター／入力の自己診断を移植。`expect_avatar` を 3 ノードで有効化。1.20.1 Forge と 26.x は対象外（26.1.2 は `client` を持たないため `//? if <26.1 {` で除外） | 3 ノードの起動試験で検査 |

**1.21.1 を先に通す**: P3-1〜P3-4 は `core`（バージョン非依存）なので CI ですぐ回せる。
P3-5/P3-6 を 1.21.1 で作り、P3-8 で他ノードへ写す。

---

## 4. 安全側の決めごと（BEE は外部由来のデータ）

- **信頼しない入力**: 長さ・件数・文字列長・テクスチャ寸法に上限を置く（`reference/bee-format.md` §1.2 と同じ）。
- **例外を投げない**: 失敗は戻り値（`BEE_OK` / 理由コード）で返し、公開文言は 1 文に固定。
- **復号は Phase 3 では扱わない**: 平文の BEE（または復号済みバンドル）だけを読む。配信・鍵は Phase 5。
- **ファイル書き込みをしない**: 読み込みとキャッシュ参照のみ（`docs/policy/` の方針に従う）。

---

## 5. リスクと未確定

| 項目 | 内容 | 扱い |
| --- | --- | --- |
| アバターのメッシュ表現 | BEE は Unity のメッシュ/マテリアルを前提にしている。Minecraft の `ModelPart`（箱）へどう落とすか | **箱 + 平面の近似**から始める（Phase 4 で拡張）。まず骨格と姿勢を優先 |
| テクスチャ | アバターのテクスチャは 64×64 のスキン形式ではない | 動的テクスチャ登録が必要（1.21.1 の API を先行調査） |
| 描画コスト | アバターはプレイヤーより重い | 同時表示数の上限・LOD は Phase 6 |
| 入力の実機 | VR バックエンドは Phase 2 の実機確認が前提 | 先にデバッグ入力を通し、実機は後追い |
| 26.x の描画 | `PlayerRenderer` の場所が違う | Phase 3 では 1.21.1 を完成させ、26.x は別作業として分離 |

---

## 6. 次の一歩（この設計での着手順）

1. ~~P3-1（レイアウト）~~ ✅ 完了（2026-12-26）
2. ~~P3-1（暗号化ブロックの外枠）~~ ✅ 完了（2026-12-26 / `core/.../bee/BeeBlock.java`）
   salt 16 / IV 16 / ciphertext（16 の倍数）の検査と切り出し。復号はしない。
3. ~~Connector の JSON 読み取り~~ ✅ 完了（`Json` + `BeeConnector`。`Password` は保持しないことをテストで固定）
4. **次: P3-2（アバター記述モデル）**。旧メモ: Connector 平文は UTF-8 JSON（仕様 §3、トップレベルは
   `{"Value": {...}}` のラッパー）。`core` は現在**実行時依存ゼロ**なので、
   外部ライブラリを足すか、必要な範囲（オブジェクト・配列・文字列・数値・真偽・null）に絞った
   **厳格な小さなパーサ**を自前で持つかを選ぶ。推奨は後者（依存ゼロを保ち、壊れた入力の拒否を
   自前でテストできる）。読む対象は `BasisBundleGenerated[]`（`Platform` / `EndByte` /
   `AssetMode` / `FormatVersion`）と `MetaData`（`BonesCount` / `ContentKind`）に限定する。
   なお **`Password` フィールドは読んでも保持・ログ出力しない**（仕様 §3.2 の注意）。
2. **P3-2/P3-3**: アバター記述と `BoneSlot` 対応（ここまで CI だけで完結）
3. **P3-5**: 1.21.1 で「アバターのメッシュを焼いて自己診断に出す」ところまで

## ネイティブ同梱での駆動検査（2026-12-28）

1.21.1 Fabric のクライアント起動試験で、`native` を `cargo build --release -p bmc-jni` して
`BASISMC_NATIVE_LIB` に渡す（`expect_running: true`）。そのうえで
`BasisMC 駆動の自己診断: OK（状態=RUNNING` を必須にした。ネイティブが読めない環境では
`NATIVE_UNAVAILABLE` も正常として扱う（自己診断側で `NativeBridge.tryLoad()` を見て判定）。
mod の run `52237948026` で 7/7 緑。

## 求解の出力 → 部位の反映（2026-12-28）

`SplitPlayerModel.setupAnim` は `ClientAnimLoop.isRunning() && hasTargets()` のときだけ
`SplitModelPose.applyIkOutput(loop.output(), this)` を呼ぶ（目標が無ければ完全バニラ）。
起動試験でも同じ経路を通し、前腕の 3 軸をログに残すようにした（run `52246161120`、7/7 緑）。

実測（`-Dbasismc.input=debug` 相当の目標、ネイティブ同梱）:

```
BasisMC 反映の自己診断: 左(x=2.334,y=0.270,z=0.770) 右(x=0.000,y=0.000,z=0.000)（部位数=11）
```

**左は回り、右は完全に 0**。`SkeletonDriver` は左右とも `writeArm`/`readArmBack` を通し、
`SplitModelPose.binding()` の添字（左前腕 4・右前腕 6）も `ClientAnimLoop` の既定と同じなので、
差分は「右手の求解が解けずに既定値のまま返る」可能性が高い（入力骨格が全 0 のため
右腕の初期姿勢が縮退している、など）。次はここを切り分ける:

1. 入力骨格に左右の腕のレスト姿勢（肩・肘・手）を入れてから求解する（自己診断の入力を作る）
2. `writeArm` の `restElbow`/`restHand` が右で 0 になっていないか確認
3. 左右で同じ目標を与えたときに `arm.read()` の出力が一致するかを core のテストで見る
   （ネイティブが要るので CI のネイティブ同梱ジョブで回す）

### 右腕が 0 だった原因と修正（2026-12-28、run `52256625582` で 7/7）

原因は 2 つで、どちらも「表が 1 か所に無い」ことから来ていた。

1. **求解側の対応表に右腕が無かった**: `ClientAnimLoop.start()` は左腕（添字 3〜5）しか
   `SkeletonBinding` に登録していなかった。`readArmBack` は「前腕も手も未登録なら何もしない」ので
   出力が単位クォータニオンのまま＝部位が 0 のままだった。
2. **描画側と添字が食い違った**: 右前腕を求解側は 6、描画側は 7 としていた（逆も然り）。

修正:
- `core/.../anim/HumanoidRest` を**骨格の添字の正本**にした（脊椎 0〜2、左腕 3〜5、右腕 6〜8、
  脚 9〜12、レスト姿勢つき）。
- `ClientAnimLoop` は `HumanoidRest` から入力骨格と対応表を作る。
- 3 ノードの `SplitModelPose.binding()` は `HumanoidRest.binding()` へ委譲（食い違いを構造的に防ぐ）。
- **x の向き**は描画側の左手系（`OUT_LEFT = +x`）に合わせる。逆向きにすると目標が届かず、
  出力が単位クォータニオンに戻る（実際に一度そうなった）。

結果（ネイティブ同梱の起動試験、デバッグ入力あり）:

```
BasisMC 反映の自己診断: 左(x=-1.334,y=1.411,z=1.591) 右(x=-1.334,y=-1.411,z=-1.591)（部位数=11）
```

左右が鏡像で回っている。CI は**左右とも非 0**を必須にした（片方 0 なら `::error`）。
また `mod.yml` の `paths` に `core/**` を足し、`includeBuild` で取り込む core の変更でも回るようにした。

### 回帰防止（core のテスト）

- 添字の**一意性と範囲**（重複すると別の部位が同じ値で動く）＋ 13 役割が登録済みであること
- デバッグ目標の**左右対称性**（xz 反転・y 一致。レスト姿勢の向きと揃っている）

core は `tests=106`。

## アバターのテクスチャ（2026-12-28、run `52272446106` で 7/7）

実行時に登録する入口を `client/DynamicAvatarTexture` に置いた。バニラの `TextureManager` に
`DynamicTexture` を登録するだけなので、loader を問わず同じ手順で動く（Fabric の
`TextureRegistry` は 1.21.1 の api パッケージに見当たらず、依存を増やさない方針にも合う）。

- `registerBlank(key, w, h, argb)` は空の画像を登録して識別子を返す（自己診断用）。
- 識別子は `basismc:avatar/<key>`。名前に使えない文字は `_` に落とす。
- 1.20.1 だけ `new ResourceLocation(ns, path)`、1.21 以降は `fromNamespaceAndPath`。

**踏んだ罠**: Fabric の `onInitializeClient` から登録すると GL がまだ無く **SIGABRT で落ちる**
（1.20.1 / 1.21.1 の起動試験が 134 で失敗）。最初のクライアント tick まで遅らせて解決した。
NeoForge は `FMLClientSetupEvent` が遅いのでそのまま動く。

CI は 3 ノード（1.20.1 Fabric / 1.21.1 Fabric / 1.21.1 NeoForge）で
`BasisMC テクスチャの自己診断: OK（id=basismc:avatar/selftest）` を必須にした。

### 次の設計（BEE の画像を実際に使う）

1. `BeeConnector` で選んだ Section の範囲 → `BeeBlock` → （Phase 5 で復号）→ 画像バイト列。
2. `NativeImage.read(InputStream)` で読む。読めない画像は 1 文のエラーにして**表示は諦める**
   （落とさない・例外を出さない）。
3. 64×64 以外は縮小せず、UV をそのまま使う（BEE の UV は画像内のピクセル座標）。
4. `AvatarMeshBuilder` の箱は既に `uvU/uvV` を持つので、`RenderType.entityCutout(id)` を
   モデルへ渡すだけで表示まで届く見込み。テクスチャの受け渡しは `SplitPlayerModel` の
   コンストラクタ引数に足す。

### テクスチャの差し替え入口（1.21.1 Fabric、run `52280541940` で 7/7）

- `client/AvatarTextures` に「表示に使う 1 枚」を置き、最初の tick で用意する
  （仮の白 64×64。BEE から読んだ画像を貼るのは次の段でここを差し替えるだけ）。
- `PlayerRendererMixin` に `getTextureLocation` の HEAD 注入を追加。`avatar` モードかつ
  テクスチャが用意できているときだけ登録した識別子を返し、`split`/`vanilla` では何もしない
  （＝バニラのスキンのまま）。未準備でも何もしないので落ちない。
- **未検証**: 実際にプレイヤーを描かない起動試験では、この差し替えが画面に出るかは分からない。
  注入が例外を出さずにロードされることまでを CI が見ている。目視確認は人の手で行う。

## 画像の展開と、見つかったタイミング依存（2026-12-28）

- `core/.../bee/BeeImage` を追加: 復号済みバイト列が PNG かを確かめ、IHDR から寸法だけ読む
  （`MIN_BYTES=33`、`MAX_SIDE=8192`、`ERR_SHORT/ERR_SIGNATURE/ERR_IHDR/ERR_SIZE`）。core は `tests=109`。
- ノード側 `AvatarTextures.setFromBytes(png, key)`: `BeeImage` で門番 → `NativeImage.read` →
  `DynamicTexture` を登録。失敗は `null`（例外を出さない）。
- 自己診断 `runImage()`: 64×64 の PNG をその場で作り、展開・登録まで通す。

**分かったこと（要対応）**: 自己診断が **GL の初期化より前に走る**ことがあり、
`反映の自己診断` が左右とも 0 になる回と、非 0 になる回がある（同じコミットで両方観測）。
そのため CI の「前腕が非 0」と「画像の自己診断」は当面 **warning** にした（RUNNING は必須のまま）。
次の対応案:

1. 自己診断のうち GL 依存のもの（テクスチャ・画像・反映）を、`Minecraft` の
   `GameRenderer` 初期化後（例: 最初の `Screen` が開いた tick）まで遅らせる。
2. 「反映」は 1 フレームではなく **20 tick 回してから**測る（dt が溜まってから見る）。
3. 直したら warning を error に戻す。

### タイミング依存の解消（2026-12-28、run `52296525406` で 7/7）

GL 依存の診断（テクスチャ・画像・反映）を **20 tick 後**へ遅らせた。遅延後の実測:

```
BasisMC 反映の自己診断: 左(x=-2.478,y=1.030,z=-0.423) 右(x=-2.478,y=-1.030,z=0.423)（部位数=11）
```

左右が鏡像で回り、画像の展開も成功。CI の「前腕が非 0」「画像の自己診断」は **error に戻した**
（warning 運用は解消）。起動直後に測ると dt が溜まらず 0 になるのが原因だった。

## 実ファイルでの復号（2026-12-28、bee ワークフロー緑）

検体はリポジトリのシークレット `BASISMC_BEE_TEST_URL` / `BASISMC_BEE_TEST_PASSWORD` から取得し、
**値もパスワードも一切ログに出さない**（`tools/bee-check/BeeCheck.java` は環境変数からのみ受け取る）。

実測（`BEE 実ファイル試験: OK`）:

- 220,251,496 バイト。**先頭 8 バイトのヘッダ**のあとが `[salt 16][IV 16][暗号文]`
  （＝`BeeLayout` の「リモート 8 バイトヘッダ」と一致）
- KDF = PBKDF2-HMAC-SHA1 / 10,000 回 / 256 bit / UTF-8 パスワード（仕様どおり）
- 末尾には**付加データ**が続き、PKCS7 のパディング検査を通せない
  ⇒ パディング無しで復号し、`{"Value"` から対応する `}` までを切り出して読む
- Connector は 2.4 MB あり、**大きな埋め込み（base64 等）**を含むため自前パーサの上限
  （文字列 1 MiB）に当たる ⇒ `UniqueVersion` / `BasisBundleGenerated` / `MetaData` だけを
  取り出して組み直し、`BeeConnector` に渡して検証
- 結果: `Connector OK（版=666ab9cf…, Section=6, JSON OK）`

### ここで人間の確認が要る点

1. **末尾の付加データ**の扱い（署名・目次・別バンドルか）。仕様書 `docs/reference/bee-format.md` に
   記述が無い。読み飛ばして良いか、検証すべきかを決めたい。
2. Connector の**大きな埋め込みの中身**（何のデータか）。メッシュ・テクスチャがここに
   入っているなら、Phase 3 の「箱＋平面」近似より先に、この形式の解釈が必要になる。
3. **目視確認**: `-Dbasismc.display=avatar` で白テクスチャ／分割モデルが見えるか。
   CI は数値までしか見られない。

## 実ファイルで確定した形式（2026-12-28・外部情報と突き合わせ）

### 訂正（2026-12-28・上流ソース `881ebff4e6dd` と突き合わせ）

上の節に書いた「単一ストリーム / PKCS7 なし / `EndByte` は平文内の終端」という結論は誤りであり、
取り下げる。根拠は検査の作り方にある: ファイル全体を NoPadding で復号すれば出力長は入力長に
一致するのが自明であり、末尾で PKCS7 検査が通らないのは、後続が別の Section（および
独立暗号化サイドカー）であり全体が 1 ブロックではないためである。Connector の平文が
whole-stream 復号で読めたのは、Connector が先頭ブロックであり暗号化側の先頭部分は
ブロック単位で一致するためである。

上流の確定形は次の通りで、`docs/reference/bee-format.md` §2〜4 と一致する。

- Connector と各 Section は `[salt 16][IV 16][AES-256-CBC/PKCS7 暗号文]` の**独立ブロック**。
  ファイル全体を 1 本の CBC ストリームとして復号してはならない。
- `EndByte` は暗号化後の Section 長。`AssetBundleEndByte` は暗号化された AssetBundle
  ブロックの長さであり、復号前に暗号化側を切り出す。
- Connector は 2.4 MB で大きな埋め込みを含む。従来は自前パーサの文字列 1 MiB 上限に当たるため
  必要な項目だけを取り出して組み直していたが、上限を入力上限と同じ 64 MiB に上げたため、
  現在の `BeeCheck` は Connector ブロックだけを PKCS7 復号して直接読む。
  実ファイルでは CI の `bee` ワークフロー（run `52308555354`）で確認済み:
  Section 6 件の範囲が Connector 直後からファイル末尾まで隙間なく並び、
  全件 `AssetBundleEndByte=0`（サイドカー導入前の形式）だった。

BasisVR 公式ドキュメントも「BEE は複数プラットフォームのアセットを含む多アセットバンドル」と
説明している点は変わらない。

次の作業は `docs/handoff/AGENT-HANDOFF.md` にまとめた（引継ぎ用・毎回更新する）。

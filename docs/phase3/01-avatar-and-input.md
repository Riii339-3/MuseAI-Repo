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

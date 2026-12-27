# Java / Native 連携設計（提出物 5）

仕様書 §3.3 への回答。

---

## 1. 方式の選定：JNI を唯一の境界とする

| 方式 | 1.20.1 (Java 17) | 1.21.1 (Java 21) | 26.x (Java 25) | 判定 |
|---|---|---|---|---|
| **JNI** | ○ | ○ | ○ | **採用** |
| Panama / FFM (JEP 454, Java 22 で正式) | ✗（17 では preview のみ） | ✗（21 は preview） | ○ | 併用は保守コスト過大 |
| JNA | ○ | ○ | ○ | 遅い。高頻度処理に不適 |
| gRPC / ソケット IPC | ○ | ○ | ○ | レイテンシ・プロセス管理が過剰 |

**結論: JNI のみ。** 対象に Java 17 が含まれる以上、Panama を共通経路にできない
（`--enable-preview` を要求する Mod は配布できない）。
Panama は将来の最適化として記録だけ残す。

---

## 2. 設計原則

1. **JNI を高頻度で往復させない。** 1 フレームあたりの JNI 呼び出しは**上限を設ける**（目標: 10 回未満）
2. **秘密情報を Java 側に置かない**（`phase0/03-security-licensing.md` §5）
3. **所有権を境界で移さない。** ハンドル ID で参照する
4. **エラーは例外にせず戻り値で返す**（JNI 境界で C++/Rust 例外を跨がせない）
5. **ABI バージョンを明示**し、jar とネイティブの不一致を検出する

---

## 3. ハンドル方式

```java
public final class NativeHandle implements AutoCloseable {
    private final long id;        // 0 = invalid
    private final long typeTag;
    // close() → nativeRelease(id)
}
```

- Native 側は `Slab<Entry>` で ID → リソースを管理
- **世代番号を含む ID**（`(generation << 32) | index`）にして、解放済み ID の誤用を検出する
- `AutoCloseable` を徹底し、`Cleaner` を保険として併用

| ハンドル種別 | 例 |
|---|---|
| `SecretHandle` | パスワード／鍵グラント（中身は Java から見えない） |
| `BeeHandle` | 取得済み BEE（Connector + Section） |
| `AvatarHandle` | ロード済みアバター（GPU/CPU リソース） |
| `NetHandle` | 接続 |
| `VrSessionHandle` | VR セッション |

---

## 4. 主要 API（案）

```java
public interface BasisNative {
    int abiVersion();

    // --- BEE ---
    long secretCreate(char[] password);                 // 渡した配列は呼び出し側でゼロ埋め
    void secretDestroy(long secret);
    long beeFetch(long secret, String url, long options); // 非同期: 完了は Future/コールバック
    int  beeStatus(long bee);                             // 0=進行中 1=完了 2=失敗
    long beeConnectorJson(long bee);                      // JSON を1回だけ取り出す（メタ表示用）
    void beeRelease(long bee);

    // --- アバター ---
    long avatarLoad(long bee, String sectionName);
    long avatarUnload(long avatar);

    // --- VR ---
    long vrOpen(int backend);            // 0=auto 1=openxr 2=openvr 3=vmc
    int  vrPoll(long session, float[] outPoses, float[] outExtra);  // 共有配列へ書き込み
    void vrClose(long session);
}
```

### 4.1 高頻度データ（VR トラッキング）の渡し方

**毎フレーム JNI で配列を作らない。** 共有バッファ方式を採る。

```
[Java]  float[] poses = nativeAllocateTrackingBuffer(nDevices * STRIDE);
        ループ:
          int count = nativeVrPollInto(poses);   // Native が既存配列へ直接書き込む
          // ↑ GetPrimitiveArrayCritical で 1 回だけ pin する
```

- `GetFloatArrayElements` / `SetFloatArrayElements` を**往復させない**（コピー 2 回を避ける）
- `GetPrimitiveArrayCritical` のクリティカルセクション内では**他の JNI を呼ばない**
- データ量: 24 デバイス × (pos 3 + quat 4 + flags) × 4B ≈ 800B/フレーム。これは十分小さい

### 4.2 逆方向（Native → Java）

- **コールバックは最小限**。原則「Java が状態をポーリングする」
- 例外的に必要なもの（取得完了、切断）だけ `AttachCurrentThread` + `CallVoidMethod`
- コールバックは**専用の単一スレッド**から発行し、順序を保証する

---

## 5. 非同期処理とエラー伝播

```
beeFetch()  → 即座に BeeHandle を返す（状態 = Running）
             → Rust 側 tokio で HTTP + 復号 + 検証
             → 完了時に状態を Completed/Failed へ遷移
Java 側      → 毎 tick beeStatus() を確認（1 回の JNI）
             → 失敗時は beeLastError() で構造化エラーを取得
```

エラー型（境界を越える形）:

| コード | 意味 | 外部に見せる文言 |
|---|---|---|
| 0 | OK | — |
| 1 | 引数不正 | 内部詳細 |
| 2 | ネットワーク | ホスト・状況 |
| 3 | フォーマット不正 | **「破損または非対応」のみ**（詳細を漏らさない） |
| 4 | 復号失敗 | **同上（パディングオラクル対策）** |
| 5 | 検証失敗（CRC/ハッシュ） | 「改ざんまたは破損」 |
| 6 | サイズ上限超過 | 上限値 |
| 7 | 未対応プラットフォーム | 利用可能な Platform 一覧 |
| 8 | リソース不足 | — |

> 3 と 4 を**外部から区別できない**ようにするのが要点（`phase0/03-security-licensing.md` §2.1）。

---

## 6. ライフサイクルとスレッド安全性

| 事象 | 挙動 |
|---|---|
| Mod 初期化 | ネイティブライブラリを展開・ハッシュ検証・`System.load`・`bmc_init()` |
| ワールド参加 | ネットワーク／VR セッション開始（任意） |
| ワールド退出 | セッション停止。**アバターは保持**（キャッシュ） |
| リソースリロード | 描画リソースのみ再生成。BEE キャッシュは維持 |
| Mod 終了 | 全ハンドル強制解放 → `bmc_shutdown()` |

- **Render thread から呼んでよい API** を明示する（`vrPollInto`, `drawPrepare` 等）
- **Server thread から呼んでよい API**（`netSend` 等）を明示する
- それ以外は「どのスレッドからでも安全（内部でロック）」だが、ブロックする可能性を文書化

### 6.1 デッドロック回避

- Native → Java コールバック中に、Java → Native を再入させない
- コールバックは「キューに積んで専用スレッドで発行」する

---

## 7. パフォーマンス目標

| 項目 | 目標 | 測定方法 |
|---|---|---|
| JNI 呼び出し回数（1 フレーム） | < 10 | カウンタをデバッグ HUD に表示 |
| VR ポーズ取得 | < 0.1 ms | `vrPollInto` の所要時間を計測 |
| BEE 復号（10 MB Section） | < 100 ms（4 コア） | ベンチマーク |
| アバター 1 体あたり描画準備 | < 0.5 ms | プロファイラ |

---

## 8. ABI 互換性

- `bmc_abi_version()` を起動時に照合。**メジャー一致を必須**とする
- 構造体を境界に渡さない（すべて配列 + プリミティブ）
- 列挙値は**明示的な数値**を固定し、並べ替えない

---

## 9. 未解決

- `[A]` VR を Native に置くか（D-05）。Java 側（LWJGL openxr）に置く場合は本設計の §4 が変わる
- `[U]` `GetPrimitiveArrayCritical` の利用が各 JVM（Temurin 17/21/25）で安全か（GC との相互作用）
- `[U]` macOS でのネイティブ署名（jar 内 `.dylib` の notarization）

---

## 10. アニメーションのバッファ境界（実装済み・脚 IK）

U-17 / P2-5 で、IK（`bmc-anim`）を Java から呼ぶ最初の経路を入れた。

- Native 側に **`f32` バッファを確保**し、その実アドレスを `long` で持つ
  （`bmc_anim_buffer_new` / `bmc_anim_buffer_free`）。
- バッファの読み書きは **スカラーだけの JNI 署名**で行う
  （`NativeBridge#bmcAnimBufferSet/Get(long, int, int, float)`）。
  配列（`jfloatArray`）は JNI 関数テーブルが要るため、いまは使っていない。
- 1 回の求解は `bmc_anim_leg_solve(inputPtr, inputLen, outputPtr, outputLen) -> i32`。
  入出力は**固定長の `f32` 配列**（脚 IK は入力 59 / 出力 51）。
- エラーは**コード**（`0` 成功 / `-1` null / `-2` 長さ不一致 / `-3` 非有限）。
  文言は Java の `AnimBridge.statusMessage(int)` が持つ。
- Java 側は `AnimBridge.Session`（`AutoCloseable`）がバッファを 1 回だけ確保して使い回す。

### 揺れ（状態を持つもの）はセッション方式

積分の状態（前フレーム位置・作業位置）は **Native 側が持つ**。Java は
`bmc_anim_session_new()` でハンドルを取り、セッションが持つバッファの実アドレス
（`bmc_anim_session_buffer(handle, which)` /
`bmc_anim_session_buffer_len(handle, which)`）へ毎フレーム**アニメーション位置だけ**を書き、
`bmc_anim_jiggle_step(handle)` を呼んで出力を読む。

- バッファは 5 種: 点（1 点 25）、パラメータ（13）、コライダ（21）、設定（10）、出力（8）。
- コライダの行列は**列優先 16 要素**（glam の `Mat4` と同じ並び）。
- `bmc_anim_jiggle_bind` で点とパラメータから木を組み直す（構造はここで読む）。
  以後の `step` が読むのは `pose` / `parent_pose` / 入力回転だけで、
  シミュレーション位置は Native 側の状態を保つ。
- ハンドルは `u64`。セッション表は `Mutex<HashMap<u64, SessionKind>>`。
  **1 スレッド 1 セッション**を前提にする（バッファの実アドレスは `reserve` で
  無効になりうるので、`reserve` 後に取り直す）。

### 脊椎（セッション + 固定区画）

`bmc_anim_spine_reserve(handle, bones)` でバッファを確保し、以後は
`bmc_anim_spine_bind` / `bmc_anim_spine_solve` を呼ぶ。

- 入力: `[レスト 位置3N + 回転4N][現在 位置3N + 回転4N][目標 32]`。
  **ボーンごとに交互ではなく、位置と回転で区画を分ける**（Rust 側の読み取り順が唯一の定義）。
- 出力: `[位置 3N][回転 4N]`。
- 目標 32 要素: 股関節（位置 3 + 回転 4）／胸（同 7）／頭（同 7）／胸の前方向 3／
  `chest_hint_weight`・`chest_index`・`clamp_hip_distance`・`hip_position_follow`・
  `hip_rotation_follow`・`head_follow`・`even_curve`・`neck_look` の 8。

### 腕（セッション + 固定区画）

`bmc_anim_arm_new(handle, is_left)` → 毎フレーム入力バッファを書いて `bmc_anim_arm_solve(handle)`。
平滑化（スワイブル・ポール・ねじれ）の状態は Native 側が持ち、**左右で 1 本ずつ**作る。

- 入力 63 要素: `ArmSolveInput` の 55（胸・肩・レスト肘・レスト手・目標・頭・ヒント・上/前/外・
  4 つの回転・真偽 5・時間 4）＋ レストの上腕回転 4 ＋ レスト前腕回転 4。
- 出力 25 要素: `ArmSolveResult` 16（valid・肘・手・ヒンジ・到達比・角度 5）＋
  上腕回転 4 ＋ 前腕回転 4 ＋ 前腕ロール角 1。

### フレーム計画（セッション + 平坦化）

`bmc_anim_plan_new(handle)` → `bmc_anim_plan_bind`（ハンドル束縛 33 要素を 1 回だけ）→
毎フレーム `bmc_anim_plan_frame`（フレーム事実 35 要素）。

- 入力: `[ハンドル 33][事実 35]`。出力は 70 要素の平坦化（`flatten_plan` の順序が唯一の定義）。
- 出力の区画: `0..17` が全体の可否・`chest_idx`・`bound_slots`、`18..26` 左腕、`27..35` 右腕、
  `36..43` 左脚、`44..51` 右脚、`52..59` フレームのフラグ、`60..61` 肩の重み、
  `62..63` 肩の解き方、`64..69` つま先。
- 列挙は数値で運ぶ: 脚の目標 `0 = なし / 1 = トラッカー / 2 = シミュレーション`、
  肩の解き方 `0 = なし / 1 = トラッカー / 2 = ソルバ`。

### 体格フィット（状態なし）

`bmc_anim_fit_new(handle)` のあと、必要な値を書いて解く。

- 体格（腕）: 入力 7（計測 6 + 最大偏差）、出力 5（腕・脚・胴の縮尺 + 腕/体の状態コード）。
  状態コードは `fit::BodyFitStatus` の宣言順（`0 = 合わせた`、`1 = 切っている`、以降は欠測の理由）。
- 腕スパンの余裕: 同じ入力を書き `bmc_anim_fit_slack` を呼ぶと出力の先頭に余裕（メートル）。
- 縮尺: 入力 13（目・腕スパン・腰の 3 サンプル × 4 + 目の許容）、出力 6
  （縮尺・状態・使用数・残差 3）。状態は `0 = データ無し / 1 = 目に一致 / 2 = 帯に収めた / 3 = 妥協`。

### 毎フレーム駆動（`AnimRuntime`・Minecraft 非依存）

`core/.../anim/AnimRuntime.java` が順序と刻みだけを持つ。

- 順序: フレーム計画 → 左腕 → 右腕 → 脊椎 → 揺れ（ツリーごと）。最初に `OK` 以外が出たら
  そのフレームは打ち切り、溜めた端数を捨てて翌フレームで立て直す。
- 刻み: 目標 **90 Hz**。`tick(dt)` は端数を溜めて固定刻みで回し、
  1 回の呼び出しで最大 **4 ステップ**（スパイラル防止）。`dt` は 0.25 秒で頭打ち。
- 入力の書き込みは呼び出し側が各 rig に直接行う（`AnimRuntime` は rig を公開するだけ）。
- 使う段は `AnimRuntime.builder()` で選ぶ（`withPlan` / `withSpine` / `withArms` / `withJiggle` / `withFit`）。

### 骨格の受け渡し（`BoneSlot` / `AnimSkeleton` / `SkeletonBinding`）

`core/.../anim/` に MC 非依存の受け皿を置いた。

- `AnimSkeleton`: 1 体分のワールド姿勢（位置 3・回転 4 の配列、最大 64 ボーン）。JNI の区画と同じ並び。
- `BoneSlot`: 役割の抽象名（`HIPS` / `SPINE` / `CHEST` / `NECK` / `HEAD` / 左右の肩・上腕・前腕・手 /
  腿・すね・足）。
- `SkeletonBinding`: 役割 → 骨格の添字（未割り当ては `-1`）。**バージョン差はここだけに閉じ込める。**

### 骨格 → rig の橋渡し（`SkeletonDriver`）

`core/.../anim/SkeletonDriver.java` が 1 フレーム分の往復を受け持つ。

1. `AnimSkeleton`（入力）→ 脊椎の姿勢（`setPose`）と目標（股関節・胸ヒント・頭）
2. 腕（左右）: 体（胸・肩）・レスト（前腕・手）・目標（手）・ヒント（肘）・体の座標系
3. `AnimRuntime.tick(dt)`（順序と刻みはランタイム）
4. 結果を `AnimSkeleton`（出力）へ: 脊椎の各ボーン、肘（前腕）と手

- 脊椎として解く骨の並びは `setSpineChain(...)` で指定し、**rig のボーン数と一致**していなければ例外。
- レストは `bindRest(rest)` で 1 回。腕のレストは毎フレームの入力から取る。
- 揺れ・計画・体格フィットは骨格と対応しないので、呼び出し側が直接扱う。

### クライアント tick の駆動（`FrameClock` / `ClientAnimLoop`）

- `FrameClock`: `System.nanoTime()` の差を秒へ。**上限 `0.25` 秒**（ポーズ明け・ロードで刻みが爆発しない）、
  初回とリセット直後は `0`、戻った時刻は基準を取り直す。
- `ClientAnimLoop`: クライアント tick から `tick(nowNanos)` を呼ぶだけ。初回に一度だけネイティブを読み、
  以後は `SkeletonDriver` を回す。**例外は投げず 1 度だけ停止**（状態 `NEW/RUNNING/NATIVE_UNAVAILABLE/FAILED`）。
  ネイティブが無いクライアントでは `NATIVE_UNAVAILABLE` で静かに止まる（クライアントは落とさない）。

### クライアントへの配線（設計のみ・未実装）

**core への依存（2026-12-26 に接続済み・tree-legacy）**: `core` は公開せず、Gradle の**合成ビルド**で取り込む。

- `mc/tree-legacy/settings.gradle`: `includeBuild('../../core')` + 依存置換
  `io.github.riiimc:basismc-core` → `project(':')`
- `core/build.gradle`: `group = 'io.github.riiimc'`（置換の照合に必要）
- `common`: `api 'io.github.riiimc:basismc-core:0.1.0'`
- ローダーモジュール: `common(...) { transitive false }` なので **core は明示**する。
  さらに**開発実行（`runClient`）の classpath にも必要**（`developmentForge`）。
  これを忘れるとコンパイルは通るが起動時に `NoClassDefFoundError` で落ちる（実際に踏んだ）。
  本番 jar へは `shadowBundle` で同梱する。

**配線済み（クライアント起動試験で確認）**

| ノード | 入口 | フック |
| --- | --- | --- |
| 1.20.1 Forge | `BasisMCForgeClient` | `TickEvent.ClientTickEvent`（`END`・FORGE バス） |
| 1.21.1 Fabric | `BasisMCFabricClient` | `ClientTickEvents.END_CLIENT_TICK`（`fabric.mod.json` の `entrypoints.client`） |
| 1.21.1 NeoForge | `BasisMCNeoForgeClient` | `ClientTickEvent.Post`（`EventBusSubscriber(Bus.GAME)` / `Dist.CLIENT`） |

| 26.1.2 / 26.4.1 Fabric | `BasisMCFabricClient` | 1.21.1 と同じ（`entrypoints.client`） |

NeoForge のクライアント側は Stonecutter の `//? if <26.1 {` で囲み、26.1 以降では外している
（イベントの形が違うため、対応時に書き分ける）。26.1 以降の NeoForge では **`EventBusSubscriber` に `bus` が無い**（`IModBusEvent` 以外はゲームバスへ
自動登録）ため、`@EventBusSubscriber(modid = ..., value = Dist.CLIENT)` だけで絞る
（FancyModLoader のソースで確認）。tick イベントの形は 1.21.1 と同じ `ClientTickEvent.Post`。
`core` の依存は 3 ツリーすべてで合成ビルド（`includeBuild`）に統一した。
`ClientAnimLoop` は 1 ノード 1 インスタンス。

- 配線先: Fabric は `ClientModInitializer` + `ClientTickEvents.END_CLIENT_TICK`、
  NeoForge/Forge はクライアント tick イベント（イベント名と登録先はバージョンで違うので実装時に実物で確認する）。
- 毎フレーム: `AnimSkeleton` をモデルの部位から埋めて `SkeletonDriver.step(dt, input, output)` を呼び、
  出力を部位へ戻す（往復の面倒は `SkeletonDriver` が見る）。

**方針（2026-12-26 決定: A = 部位を分割する）**

分割の計算は `core/.../anim/PartSplit.java` に置いた（MC 非依存・単体テストあり）。

- `splitVertical(ピボット, 立方体オフセット, サイズ, テクスチャ原点, 上側の割合)` → `[上, 下]`
- 上: ピボット・立方体はそのまま、高さだけ `sizeY * fraction`
- 下: ピボットを関節（`pivotY + sizeY * fraction`）へ移し、立方体は新しいピボットからの相対、
  高さ `sizeY * (1 - fraction)`
- テクスチャ: U/V 原点は親のまま。**下半分の側面だけ V を上側の高さだけずらす**（`sideVShift`）ので
  テクスチャが連続する。側面の V 原点は `sideUvV(part, sizeZ)`。

分割する部位と数値の表は `core/.../anim/HumanoidSplit.java` に持たせた（Mojang マッピングでの
{@code PlayerModel} の既定値。1.20.1 系で共通）。

| 元の部位 | 上（役割） | 下（役割） | 関節の高さ |
| --- | --- | --- | --- |
| `body`（0,0,0 / 8×12×4） | 胸 `CHEST` | 骨盤 `HIPS` | 6 |
| `right_arm` / `left_arm`（±5,2,0 / 4×12×4） | 上腕 `*_UPPER_ARM` | 前腕 `*_FOREARM` | 8 |
| `right_leg` / `left_leg`（±1.9,12,0 / 4×12×4） | 腿 `*_UPPER_LEG` | すね `*_LOWER_LEG` | 18 |

残る作業（各バージョンのクライアント層）: `PlayerModel` を組み替える（`body` → 骨盤+胸、
腕 → 上腕+前腕、脚 → 腿+すね）、作った部位を `BoneSlot` に割り当て、tick で `SkeletonDriver` を回す。

**以前の整理（判断の記録）**: バニラの `PlayerModel` は 6 部位（`head` / `body` / 左右の腕・脚）しか持たず、
`BoneSlot` の前腕・手・すね・足に相当する部位が無い。そのため 2 ボーン IK（腕・脚）は
`has_leg_frame` / 腕の `has` が立たず**そのままでは動かない**。選択肢は:

1. **部位を分割する**（`body` を骨盤と胸に、腕を上腕と前腕に、脚を腿とすねに割る）。見た目は Basis に一番近いが、
   モデルのメッシュ分割とレンダラ側の変更が要る（Phase 2.7 の本題）
2. **6 部位だけで動かす**（脊椎と頭だけ。腕・脚の IK は無効）。実装は軽いが「自然な姿勢」の出口条件を満たさない
3. **アバター（Phase 3 の BEE/スキン）にだけ適用する**。バニラのプレイヤーモデルは触らない

推奨は 1（Phase 2.7 の出口条件に直結するため）。実装前に方針を決める。

### 既知の未達

- **§7 の「JNI 呼び出し < 10 回/フレーム」を満たしていない。** いまは 1 要素ずつ
  転送するので 1 回の求解で 110 回呼ぶ。一括転送（`ByteBuffer` + `GetDirectBufferAddress`、
  または `GetFloatArrayElements`）を入れるまで**開発・試験用の経路**として扱う。
- 繋いであるのは**脚 IK・揺れ・脊椎・腕・フレーム計画・体格フィット**（`bmc-anim` の公開 API は全て Java から呼べる）。
- クライアントのフックは 7 ノードに入っている（下表と末尾の節を参照）。部位の分割（Phase 2.7）は
  1.20.1 Fabric / 1.21.1 Fabric / 1.21.1 NeoForge で実装済み。

## 描画（Phase 2.7）: 分割モデルと Mixin の検証状態

- 分割メッシュ `SplitHumanoidMesh`、モデル差し替え `PlayerRendererMixin`、骨格対応 `SplitModelPose`、
  肘への反映（`SplitPlayerModel#setupAnim`）は **1.20.1 Fabric / 1.21.1 Fabric / 1.21.1 NeoForge** に入っている。
- **Mixin の検査**: 起動試験はタイトル画面までなので、プレイヤーの描画（`PlayerRenderer` の生成）が走らない。
  「モデルを適用しました」のログでは検査できないため、`BasisMixinPlugin#onLoad` が設定の読み込み時に印を出し、
  CI が `expect_mixin: true` のノード（上記 3 つ）でそのログを検査している。
  2026-12-26 の実行（`52078418225`）で 3 ノードとも通過＝**Mixin 設定は登録・読み込みされている**。
- **未確認**: 注入の中身（`model` の差し替え）が実際に効くかは、ワールドに入って誰かが描画される場面でのみ確認できる。
  26.1 以降は `PlayerRenderer` の場所が変わるため、描画のファイルは `//? if <26.1 {` で外している。

## 一括転送（案 A・2026-12-26 採用）

- 方針: `bmc-jni` に **`jni` クレート**を入れ、ネイティブが確保したバッファを
  **Java のダイレクト `ByteBuffer`** として 1 度だけ渡す。以後は `putFloat`/`getFloat` で書き読みする
  （1 要素ごとに JNI を叩かない）。`unsafe` は `bmc-jni` に閉じたまま。
- 入口: C ABI `bmc_anim_write_floats` / `bmc_anim_read_floats`、
  JNI `NativeBridge.bmcAnimDirectBuffer(ポインタ, 要素数)` → `NativeBridge.direct(...)`（バイト順を環境に合わせる）。
- 適用範囲: **全リグの入出力**（脚 IK・揺れ・脊椎・腕・計画・体格フィット）。`AnimBridge` の
  `writeRaw`/`readRaw` がポインタ（と長さ）ごとに `BulkView` を 1 度だけ作り、
  以後は `FloatBuffer` で書く・読む。使えない環境では自動でスカラー経路へ落ちる。
  これで 1 求解あたりの JNI 呼び出しは「バッファ取得 + 求解 1 回」の**数回**になる。
- **実測**: `NativeBridge.jniCalls()`（ダイレクトバッファ取得・スカラー経路・各求解の入口で数える）を使い、
  `JniCallBudgetTest` が**1 フレームの呼び出しが 10 回未満**であることを CI で表明している（§7 の達成）。
  1 フレーム目はダイレクトバッファの確保で増えるため、2 フレーム目以降を測る。
- 検証: `DirectBufferTest`（Java から書いて JNI で読む／その逆、未初期化は 0）と、脊椎経由の
  `SkeletonDriver` テストがそのまま通ることで確認。
- 残り: 揺れ・腕・計画・体格フィット・脚 IK の入出力も同じ形へ移す（§7 の「<10 回/フレーム」へ）。

## 見た目の検証基盤（2026-12-26）

プレイヤーは起動試験では描かれないため、**描画経路の自己診断**を起動時に 1 度だけ回す。

- `SplitMeshSelfTest`: `SplitHumanoidMesh.definition().bakeRoot()` → `SplitPlayerModel` を組み立て、
  骨格に 90 度（Z 軸）を入れて `SplitModelPose.applyIkOutput` を当て、前腕の `zRot` が π/2 になるかを確かめる。
- 成功時: `BasisMC 描画の自己診断: OK（部位数=11, 前腕 zRot=1.571）`
- 失敗時: `BasisMC 描画の自己診断に失敗しました: <例外>: <理由>`（CI は OK が無い / NG を失敗にする）
- 起動点: Fabric は `ClientModInitializer`、**NeoForge は MOD バスの `FMLClientSetupEvent`**
  （`ClientTickEvent` はタイトル画面では来ないため）。
- 部位名の差: 1.21 系の `PlayerModel` は `left_pants` / `right_pants` を要求する（1.20.1 は `left_pant`）。
  余分な子は無害なので**両方**用意する。
- 結果（`52113296878`）: 1.20.1 Fabric / 1.21.1 Fabric / 1.21.1 NeoForge の 3 ノードで **OK**。

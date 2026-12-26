# U-01〜U-20 調査結果

仕様書 §16 の未解決事項について、`調査対象 / 公式資料 / ソースコード上の根拠 / 確認できた事実 / 推測・未確認事項 / 実装への影響 / 推奨案 / 残っている課題` を記録する。

マーカーは `docs/README.md` の凡例に従う。

## サマリ表

| ID | 項目 | 状態 | 決めれば前に進めるか |
|---|---|---|---|
| U-01 | BEE Loader | [V] 判明 | 設計確定済み |
| U-02 | BEE Memory | [P] 部分判明 | Phase 3 までに確定 |
| U-03 | BEE Extension | [P] 方式決定済み | ✅ D-01 承認 |
| U-04 | BEE Crypto | [V] 判明（実物未検証） | テストベクタ作成が前提 |
| U-05 | BEE Tooling | [P] 方式決定済み | ✅ D-02 承認 |
| U-06 | Networking | [P] 暗号は判明、パケット未精読 | Phase 5 |
| U-07 | Relay | [U] 未確認 | Phase 5 |
| U-08 | Native Networking | [P] 方針確定 | D-03 |
| U-09 | VDXR | [U] 未確認 | 実機検証が必要 |
| U-10 | VMC | [P] プロトコル存在確認 | Phase 2 |
| U-11 | Quest 3 表情 | [U] 未確認 | 実機検証が必要 |
| U-12 | Vulkan/GL 共有 | [P] MC 26.2 の Vulkan が前提を変えた | ✅ D-04 承認（Entity 描画方式） |
| U-13 | Iris 統合 | [P] 方式の比較は可能 | **D-04 と同時** |
| U-14 | Super Resolution | [U] 未確認 | Phase 4 |
| U-15 | Oculus(1.20.1 Forge) | [P] 非対応の事実は判明 | D-08 |
| U-16 | VR API | [P] 構成方針は確定 | D-05 |
| U-17 | Physics/IK | ✅ **解決（E2）** 移植対象を特定 | [`06-u17-ik-physics.md`](06-u17-ik-physics.md) |
| U-18 | Stonecutter | [P] 構成確定（7 ノード） | ✅ D-07 承認 |
| U-19 | Native Build | [P] 方針確定 | D-03 |
| U-20 | Security | [P] 方針作成済み | 継続課題 |

---

# U-01 BEE Loader（BasisVR の実際のロード API）

- **調査対象**: BEE をどう読み、どう復号し、どうアセットへ渡すか
- **公式資料**: `[DOC]` https://docs.basisvr.org/en/docs/advanced/bee-files
- **ソースコード上の根拠**: `[SRC] BasisIOManagement.cs`（`DownloadBEEEx`, `DownloadConnectorOnlyEx`, `DownloadRangeInternal`）、`BasisEncryptionToData.cs`、`BasisBeeManagement.cs`
- **確認できた事実** [V]:
  - 8 バイト Int64 LE ヘッダ → Connector → 選択 Section の順に **HTTP Range で 3 往復**（メタのみなら 2 往復）
  - `Range` 送信に対し **200 が返ると失敗**（Range 非対応ホストは明確に拒否）
  - `Content-Range` を検査。416 は専用エラー
  - Unity への受け渡しは `AssetBundle.LoadFromMemoryAsync(decryptedBytes, crc)`
  - 復号は「メモリ上のバイト列」と「ディスク上のレンジ」の両対応（`BasisBundleSection`）
  - ディスクキャッシュは Int32 LE ヘッダ + Connector + 選択 Section のみ
- **推測・未確認事項** [U]: ホスト型（`BasisServerHostedBee`）の Range 供給はサーバー実装依存で、HTTP とは別経路
- **実装への影響**: Native 側の HTTP クライアントは「Range 必須・206 前提・リダイレクト追従・max bytes 上限」を実装する必要がある
- **推奨案**: Native（Rust）に `bee-fetch` モジュールとして実装。HTTP/1.1 Range + `If-None-Match`/`If-Modified-Since` 再検証。TLS は rustls。
- **残っている課題**: プロキシ環境・自己署名証明書の扱い（Minecraft 側の設定と衝突しないか）

---

# U-02 BEE Memory（復号データ・AssetBundle・アセットの保持期間）

- **調査対象**: 復号後のデータがいつまで残るか、いつ解放されるか
- **公式資料**: なし（ドキュメントに記載なし）
- **ソースコード上の根拠**: `[SRC] BasisLoadhandler.cs`（`UnloadBundle`, 参照カウント）、`BasisBeeConstants.TimeUntilMemoryRemoval = 30`、`BasisBEEExtensionMeta`
- **確認できた事実** [V]:
  - 復号結果は `byte[]` → `AssetBundle.LoadFromMemoryAsync` に渡され、その後 Unity の管理下に入る
  - アンロード用の管理が存在する（`BasisLoadhandler` にアンロード経路）
  - `TimeUntilMemoryRemoval = 30`（秒）という猶予値が存在する
  - キャッシュは**暗号化済み** `.bee` を保持する（平文キャッシュではない）
- **推測・未確認事項** [P]: 「常時全モデルをメモリに保持」ではないことは読み取れるが、正確な解放条件（参照カウントかタイマーか）は未確定
- **実装への影響**: BasisMC は独自に「アセット単位の参照カウント + 明示アンロード」を持つべき
- **推奨案**: `AvatarHandle` に参照カウント。0 になったら猶予時間（既定 30 秒）後に GPU/CPU リソース解放。平文バッファはアップロード直後にゼロ埋め破棄。
- **残っている課題**: Basis と異なる解放方針を採る場合、理由と影響を記録する（仕様 §6.5）→ `decisions/README.md` D-09

---

# U-03 BEE Extension（Minecraft 向け Section の構築方法）

- **調査対象**: Minecraft 用の Section をどう作るか
- **公式資料**: `[DOC]` BEE ファイル（Section の概念、Generic フォールバック）
- **ソースコード上の根拠**: `[SRC] BasisBundleConnector.cs`（`GenericPlatform`, `GltfAssetMode`, `SceneAssetMode`, `GameObjectAssetMode`, `PlatformMatch`）、`BasisGltfAvatarLoader.cs`（Generic の実ロード経路）
- **確認できた事実** [V]:
  - Section は `Platform` 文字列で選択される。**未知の値は単に無視される**（例外にならない）
  - `Generic`（`AssetMode = GLTF`）Section は「暗号化された `.glb` + `GenericAvatarDataJson`」
  - Generic は「そのプラットフォーム向け Section が無い場合のみ」使われる
  - 既存 Section を Minecraft 側で再利用する手段は無い（AssetBundle は Unity 専用）
- **推測・未確認事項** [P]: `GenericAvatarDataJson` の具体的なスキーマ（Unity のヒューマノイドリグ記述）は Minecraft のボーン構成と一致しない
- **実装への影響**: Minecraft 向けアセット形式の決定が BEE 全体設計を左右する
- **推奨案**: **`Platform: "Minecraft"` を新設**し、`AssetMode` に Minecraft 用の値を追加する（D-01）。
  根拠: 未知 Platform は無視されるため BasisVR 側の互換性を壊さない。Generic GLB はフォールバックとして併存させる。
- **残っている課題**: 新 `Platform` を Basis 公式に提案するか、独自拡張として文書化するか

---

# U-04 BEE Crypto（暗号パラメータ・バイナリ構造の完全な照合）

- **調査対象**: 暗号方式とバイナリ構造
- **公式資料**: `[DOC]` bee-files（AES-256 / PBKDF2-SHA1 10,000 / salt 16 / salt|IV|ciphertext）
- **ソースコード上の根拠**: `[SRC] BasisEncryptionWrapper.cs` 全編
- **確認できた事実** [V]: `docs/reference/bee-format.md` に全記載。要点:
  - **AES-256-CBC + PKCS7**（ドキュメントには CBC の記載が無いため、ここはソースが唯一の根拠）
  - PBKDF2-HMAC-SHA1、10,000 回、UTF-8 パスワード、鍵 32 バイト
  - ブロック = `salt(16) || IV(16) || ciphertext`
  - 並列復号は 16 バイト境界分割 + 直前暗号文ブロックを IV に使う標準 CBC 部分復号
  - 鍵グラント形式 `\u0001basis-keys-v1:` + `u16 count || count×(salt16,key32)`
- **推測・未確認事項** [U]: **実 BEE ファイルでの検証が未実施**。Basis 側の実装と本理解が一致するかは、テストベクタでしか保証できない
- **実装への影響**: 復号器の正しさがプロジェクト全体の前提
- **進捗（2026-12-24）**: テストベクタを生成済み（`tests/vectors/`、11 種、64 チェック）。
  `tools/bee-ref/` にリファレンス実装を置いた。**ただし自作ベクタであり証跡レベルは E2**。
  Basis 生成の実物 BEE での検証（E3/E4）は未達。
- **推奨案**: Phase 1 の最初に「テストベクタ生成」を行う。
  1. Basis SDK（Unity）で小さな BEE を 1 つ生成できる環境を用意できるか確認
  2. 難しければ、本仕様に従って**自前で BEE を書き、自前で読む**相互検証に留め、その旨を明記する
- **残っている課題**: テストベクタの入手経路（D-02 と連動）

---

# U-05 BEE Tooling（Minecraft 向け BEE 生成・配信方法）

- **調査対象**: BEE をどう生成するか
- **公式資料**: `[DOC]` bee-files（ビルド時にパスワードを設定）
- **ソースコード上の根拠**: `[SRC] BasisBeeManagement.cs`（生成は SDK/Editor 側）、`Tools/` ディレクトリには `GpuTests` のみ
- **確認できた事実** [P]:
  - BEE 生成は **Unity Editor の SDK パイプライン**で行われる
  - スタンドアロンの BEE 生成 CLI はリポジトリ内に存在しない（`Tools/` 直下を確認）
  - 生成形式は `reference/bee-format.md` の通りで、**形式自体は Unity 非依存**
- **推測・未確認事項** [U]: 生成側のコード（`BasisBeeBuilder` 等）の詳細は未精読
- **実装への影響**: Minecraft 向け Section を含む BEE を作るには、Unity を介さない**独自ライター**が必要になる可能性が高い
- **推奨案**: D-02 で決定。
  - 案A: 独自 BEE ライター（Rust）を実装。既存 Section を保持したまま Minecraft Section を追加する「追記ツール」も作る
  - 案B: Unity SDK を必須にし、Minecraft 用アセットを Unity 経由で焼く（Unity ライセンスとパイプラインが重い）
  - 案C: 配信は BasisVR 側で行い、Minecraft は Generic のみ読む（機能制限が大きい）
- **残っている課題**: 案A を採る場合、Basis のビルダーが出力する JSON フィールドの完全一致が必要（`[U]`）

---

# U-06 Networking（LiteNetLib の通信・パケット仕様）

- **調査対象**: パケット形式・シリアライズ・接続確立
- **公式資料**: `[DOC]` network-syncing（UDP/LiteNetLib、Unreliable と Reliable/Ordered の使い分け、プロトコルバージョン検査）
- **ソースコード上の根拠**: `[SRC] Basis Server/BasisNetworkCore/Encryption/*`、`Basis Server/Packages/com.basis.transport.litenetlib/`
- **確認できた事実** [V]:
  - トランスポートは LiteNetLib（UDP）。配信保証はメッセージ種別ごとに選択
  - P2P（Direct）リンクの暗号: X25519 → HKDF-SHA256（salt = 両公開鍵の連結、info = `basis-crypto-v1-ab` / `-ba`）→ ChaCha20-Poly1305
  - サーバーリンクの鍵: `basis-server-link-v1-c2s`
  - メッセージ暗号: nonce = `counter(8,LE) || channel(1) || deliveryMethod(1) || stream(1) || domain(0x4D)`、AAD に domain
  - パケット末尾に `tag(16) || counter(8)` を付与。受信側は 1024 エントリのリプレイ窓で検証
  - プロトコルバージョン不一致はサーバーが接続拒否
- **推測・未確認事項** [U]: シリアライズ（`Serializable/`）とメッセージ ID 体系は未精読。LiteNetLib の接続確立（ConnectRequest 等）の再現可否は未評価
- **実装への影響**: 「BasisVR と直接相互接続する」ことは BasisMC の要件ではない（仕様 §10 は Minecraft のサーバー連携が主題）。ただし暗号方式は踏襲する
- **推奨案**: 暗号レイヤは Basis と同一プリミティブ・同一 nonce 構成を採用（相互運用可能な設計）。トランスポートは独自実装でよいが、**Reliable-UDP 相当を自前実装するコストを過小評価しない**
- **残っている課題**: LiteNetLib 完全互換が必要か、それとも「同等機能の独自実装」で足りるかの判断（D-03）

---

# U-07 Relay（Relay 通信の暗号化方式）

- **調査対象**: Relay 経由の暗号
- **公式資料**: `[DOC]` network-syncing（サーバー中継が既定）
- **ソースコード上の根拠**: `[SRC]` `BasisNetworkCore/Transport/`, `Protocol/` は未精読
- **確認できた事実** [P]: サーバーリンク用の鍵導出（`basis-server-link-v1-c2s`）とメッセージ暗号が存在する。したがって「クライアント↔サーバー区間」は暗号化される
- **推測・未確認事項** [U]: Relay が「サーバーが復号して中継する」のか「エンドツーエンドで暗号化されたまま中継する」のかが未確定。**この違いはサーバーがアバターデータを検証できるかどうかに直結するため、断定しない**
- **実装への影響**: Minecraft のサーバーは通常「サーバー権威」であり、E2E 暗号化と相性が悪い
- **推奨案**: BasisMC の Minecraft サーバー連携では「クライアント↔サーバー区間の暗号化」を採用し、E2E は採用しない（サーバーが位置情報を検証できないとチート対策が破綻する）。この差分は記録する
- **残っている課題**: Basis の Relay 実装の確認（Phase 5 で必須）

---

# U-08 Native Networking（Native による互換実装の方法）

- **調査対象**: C#/LiteNetLib の Native 移植
- **公式資料**: なし
- **ソースコード上の根拠**: `[SRC]` `BasisChaCha20Poly1305.cs`, `BasisHkdf.cs`, `BasisX25519.cs`（アルゴリズムは標準）
- **確認できた事実** [V]: 使用プリミティブはすべて標準（X25519, HKDF-SHA256, ChaCha20-Poly1305, SHA-256）。**Rust の `x25519-dalek` / `hkdf` / `chacha20poly1305` で同一結果が得られる**
- **推測・未確認事項** [P]: LiteNetLib の再送・順序保証アルゴリズムの詳細は未移植検討
- **実装への影響**: 暗号は移植容易。トランスポートは工数大
- **推奨案**: Rust 実装。暗号は確立済みクレートを使用。トランスポートは Phase 5 で「自前 Reliable-UDP」か「QUIC ベース」を再検討（Minecraft 側は TCP なので、別トランスポートを併走させる設計になる）
- **残っている課題**: Rust クレートのライセンス確認と、`no_std` 不要の確認

---

# U-09 VDXR（SteamVR 仮想トラッカーの取得可否）

- **調査対象**: Virtual Desktop の VDXR 経由で SteamVR の仮想トラッカーが取れるか
- **公式資料**: なし（SlimeVR / Virtual Desktop の一次資料を特定できていない）
- **ソースコード上の根拠**: なし
- **確認できた事実**: なし
- **推測・未確認事項** [U]: 仕様書の記載どおり「断定しない」。`XR_HTCX_vive_tracker_interaction` は OpenXR の拡張として存在するが、VDXR がそれを実装しているかは未確認
- **実装への影響**: FBT の主要経路が左右される
- **推奨案**: **Runtime 非依存の経路（VMC/OSC）を第一級の入力として実装する。** OpenXR/OpenVR のトラッカー拡張は「あれば使う」扱いにする。これにより VDXR の可否に実装が依存しなくなる
- **残っている課題**: 実機（Quest3 + VD + SlimeVR）での検証。Phase 2 の受け入れ条件に入れる

---

# U-10 VMC（SlimeVR VMC / OSC の詳細仕様）

- **調査対象**: VMC プロトコル、VRChat OSC
- **公式資料**: `[SRC]` SlimeVR-Server（`server/core/src/main/java/dev/slimevr/osc/VMCHandler.kt`, `VRCOSCHandler.kt`, `OSCRouter.java`, `VRMReader.kt`）
- **ソースコード上の根拠**: SlimeVR-Server リポジトリのファイル構成を確認 [V]
- **確認できた事実** [V]: SlimeVR は **VMC**（`VMCHandler`）と **VRChat OSC**（`VRCOSCHandler`, `OSCQuery`）の両方を出力できる。設定項目も GUI に存在（`VMCSettings.tsx`, `VRCOSCSettings.tsx`）
- **推測・未確認事項** [P]: VMC のメッセージ仕様（`/VMC/Ext/Bone/Pos` 等、OSC over UDP、ポート既定 39539）は一般的な仕様として知られているが、**本調査で一次資料を取得していないため [U] 扱い**
- **実装への影響**: OSC/UDP 受信は Native 側の軽量モジュールで実装可能
- **推奨案**: Native に OSC パーサ（UDP, bundle 対応）を置き、`TrackingSource` の 1 実装として VMC を追加。OpenXR/OpenVR と同一の共通 Tracking API に正規化する
- **残っている課題**: VMC 仕様書の一次確認、VRCOSC の OSCQuery 対応可否

---

# U-11 Quest 3 表情（Virtual Desktop 経由の取得可否）

- **調査対象**: Quest3 の顔/表情情報が PC 側で取れるか
- **公式資料**: Meta Movement SDK（一次資料未取得）
- **ソースコード上の根拠**: なし
- **確認できた事実**: 仕様書の記載どおり、**Quest 3 には視線追跡専用ハードは無い**。音声ベース表情推定は Quest 本体上の SDK 機能
- **推測・未確認事項** [U]: PCVR 経由で PC 側プロセスが表情係数を取得できるかは未確認
- **実装への影響**: 表情同期を「前提」にした設計にしてはならない
- **推奨案**: 表情は「供給されれば使う」オプション入力とし、無い場合はまばたき・リップシンクのローカル推定で代替。**BasisVR 側の表情同期仕様を先に確認する**（U-17 と同時）
- **残っている課題**: 一次資料の取得と実機検証

---

# U-12 Vulkan（OpenGL との描画リソース共有）

- **調査対象**: Minecraft 描画と Vulkan の共存
- **公式資料**: `[REL]` Minecraft 26.2 公式リリースノート（Vulkan 実験実装、Vulkan 1.2 + dynamic rendering + push descriptors、reversed depth buffer、`graphics_capabilities` イベント、macOS は MoltenVK）
- **ソースコード上の根拠**: なし（Minecraft 側は未調査）
- **確認できた事実** [V]/[REL]:
  - **Minecraft 26.2 で Vulkan バックエンドが公式に入った**（実験的）。26.4 では既定を Vulkan にする方針
  - 26.2 で**反転深度バッファ**に変更
  - 26.2 で描画 API 選択設定（Default / Prefer Vulkan / Prefer OpenGL）が追加
  - 26.4 系で「OpenGL で描画する Mod は影響を受ける」と Mojang が警告
- **推測・未確認事項** [U]: Minecraft の Vulkan バックエンドに対して外部 Mod がリソース共有（external memory/semaphore）できるか。公式 API は提供されていないと見られる
- **実装への影響**: **仕様書 §9.3 の前提（Minecraft は OpenGL）が 26.x で崩れる。** 1.20.1/1.21.1 と 26.x で描画戦略を分ける必要がある
- **推奨案**: 「Minecraft の描画パイプラインに載せる」方式を第 1 候補とし、Native Vulkan 独立描画は 26.x 系でのみ実験的に扱う。詳細は `architecture/06-rendering.md`、決定は **D-04**
- **残っている課題**: 26.4 で Vulkan が既定になった場合の Mod 側の正攻法（公式に interop API が出るか）

---

# U-13 Iris（Shader Pack の描画パスへの統合）

- **調査対象**: Iris との統合
- **公式資料**: `[REL]` Iris のリリース情報・FAQ
- **ソースコード上の根拠**: なし
- **確認できた事実** [REL]:
  - Iris は Fabric と **NeoForge 1.21.1 以降**をサポート。**Forge は非対応**
  - Iris は **Vulkan 非対応**（26.2 対応時に「Vulkan is not supported」と明記）
  - 1.20.1 Forge では Oculus + Embeddium が対応系。Iris と Embeddium は併用不可
  - 26.4/26.4.1 は Iris 1.12.5 + Sodium 0.9.4。1.21.1 は Iris 1.8.14-beta + Sodium 0.8.13
- **推測・未確認事項** [P]: Iris の描画パスへの「エンティティとして参加」が実際に成立するかは実装検証が必要
- **実装への影響**: 仕様書 §12 の互換性マトリクスはバージョンごとに異なる。単一の実装で全バージョン同品質は不可能
- **推奨案**: 「Minecraft の Entity 描画として統合」を本線に据える（Iris の shadow/depth パスに自動的に乗る）。Native Vulkan 独立描画は Iris 互換を**諦める**選択になる。→ D-04
- **残っている課題**: Shader Pack ごとの実測（仕様書 §9.4 のチェックリスト）

---

# U-14 Super Resolution（バージョンごとの OpenGL / Vulkan 連携）

- **調査対象**: `IReallyWantToSleep/superresolution` との相互運用
- **公式資料**: 上記リポジトリ（本調査では未取得）
- **ソースコード上の根拠**: なし
- **確認できた事実**: なし
- **推測・未確認事項** [U]: 当該 Mod の対応バージョン・バックエンドが未確認
- **実装への影響**: 描画結果を独自ターゲットに書くと超解像 Mod と衝突する可能性
- **推奨案**: 「Minecraft のフレームバッファに直接描く」方式なら衝突リスクが最小。独自ターゲット方式は非推奨
- **残っている課題**: 当該リポジトリの実装調査（Phase 4）

---

# U-15 Oculus（1.20.1 Forge での Shader Pack 互換性）

- **調査対象**: 1.20.1 Forge での Shader Pack 互換
- **公式資料**: `[REL]` Iris/Oculus のリリース情報
- **ソースコード上の根拠**: なし
- **確認できた事実** [REL]: 1.20.1 Forge には Iris のビルドが無く、**Oculus（Iris の Forge 移植）+ Embeddium** が対応系
- **推測・未確認事項** [P]: Oculus と Iris の描画フックは同一系譜だが API 差異は未検証
- **実装への影響**: 1.20.1 Forge では互換対象 Mod が別物になる
- **推奨案**: `ShaderCompat` を Adapter 化し、1.20.1 Forge のみ Oculus 系を対象にする。**バージョン間で機能差が出ることを明示的に許容する**（D-08）
- **残っている課題**: Oculus の実測（Phase 4、1.20.1 Forge 環境が必要）

---

# U-16 VR API（OpenXR / OpenVR 共通 API）

- **調査対象**: 共通 Tracking API の設計
- **公式資料**: OpenXR 仕様、OpenVR API（一次資料は本調査で未取得）
- **ソースコード上の根拠**: `[SRC]` LWJGL3 に `modules/lwjgl/openxr` と `modules/lwjgl/vulkan` が存在することを確認 [V]
- **確認できた事実** [V]: **LWJGL に OpenXR バインディングが存在する**（Java から直接叩ける）。Minecraft は LWJGL を同梱している
- **推測・未確認事項** [P]: Minecraft 同梱の LWJGL バージョンに openxr モジュールが含まれるかは未確認（同梱物は絞られている可能性）
- **実装への影響**: 「Java 側で OpenXR を叩く」選択肢が現実味を持つ。ただし仕様書は Native 側での VR 連携を想定
- **推奨案**: VR Runtime 連携は **Native 側**（Rust: `openxr` クレート / C++: OpenVR SDK）に置き、Java へは「ポーズの配列」だけを渡す。理由: 高頻度・低遅延、および JNI 往復削減。LWJGL 経由は将来の選択肢として記録
- **残っている課題**: `openxr` クレートの成熟度、OpenVR の Rust バインディングの保守状況

---

# U-17 Physics（BasisVR の IK・物理挙動の移植） — ✅ 解決

**結論は [`06-u17-ik-physics.md`](06-u17-ik-physics.md) に分離した**（長いため）。要点だけ:

- **IK は Basis 独自実装** `[SRC] Basis/Packages/com.basis.shim/Shims/BasisIKShim.cs`
  （リム / 腕 / チェーン を Burst ジョブで解く）+ `[SRC] .../eeriemovement/Spine/RalivIKSpine.cs`（脊椎）
- **物理は JigglePhysics のフォーク** `[SRC] Basis/Packages/com.gator-dragon-games.jigglephysics/Scripts/JiggleJobSimulate.cs`
  （Verlet + カプセルコライダ + 空間グリッド + substeps + 風）
- **`hvr-ik`（FullTiger）は Basis から参照されていない**（0 件）→ 移植不要
- **VRM SpringBone ではない**（VRM は MToon シェーダのみ）。§5.3 の推測は否定された
- 移植先は `native/crates/bmc-anim`（純 Rust）。`Cilbox` と `JiggleMemoryBus` は移植しない
- 証跡レベル **E2**。実機一致（E4）は Phase 2 の完了条件に置く

---

# U-18 Stonecutter（全バージョン・ローダーの共通化範囲）

- **調査対象**: Stonecutter の構成と限界
- **公式資料**: `[DOC]` https://stonecutter.kikugie.dev/wiki/start/
- **ソースコード上の根拠**: 公開テンプレート（Stonecutter 0.9.8 / Architectury Loom 1.17）の構成を確認 [V]
- **確認できた事実** [V]:
  - Stonecutter は「1 バージョン=1 サブプロジェクト」を生成し、`//? if >=1.21.11 {` 形式のコメント条件で分岐する
  - `stonecutter active "26.3-fabric"` で「編集対象バージョン」を切り替える
  - 既存の多ローダーテンプレートは **Fabric + NeoForge** が主。Forge 併用は 1.20.1 のみ `constants.match(..., "forge")` で扱う例がある
  - 26.1 以降は**難読化解除済み**のため remap 不要（Loom の remap 有無がバージョンで変わる）
- **推測・未確認事項** [P]: 1.20.1 Forge + 1.21.1 NeoForge + 26.x を**単一 Stonecutter ツリー**で扱えるかは未検証。Java ツールチェーンが 17/21/25 の 3 系統になる
- **実装への影響**: ビルド構成の複雑度が大きい
- **推奨案**: `architecture/03-stonecutter.md` の 2 段構え（Stonecutter ツリーを「Java ツールチェーン系統」で 2 分割）を提案。→ **D-07**
- **残っている課題**: 実ビルドでの検証（Phase 1 の最初の作業）

---

# U-19 Native Build（OS・CPU アーキテクチャ別ビルド）

- **調査対象**: 配布バイナリ
- **公式資料**: GitHub Actions ドキュメント
- **ソースコード上の根拠**: なし
- **確認できた事実**: なし（設計判断のみ）
- **推測・未確認事項** [U]: macOS の署名・公証、Windows の ARM64 需要
- **実装への影響**: ビルドマトリクスが CI コストに直結
- **推奨案**: 第一弾は `windows-x86_64`, `linux-x86_64`, `macos-aarch64`, `macos-x86_64` の 4 種。Windows ARM64 は需要を見て追加。詳細は `architecture/08-ci.md`
- **残っている課題**: macOS の notarization を GitHub Actions でどう扱うか

---

# U-20 Security（パスワード漏洩・不正利用への対策）

- **調査対象**: 秘密情報の扱い全般
- **公式資料**: `[DOC]` bee-files（「URL とパスワードを知る者は復号できる」「コンテンツに秘密を入れないこと」）
- **ソースコード上の根拠**: `[SRC] BasisEncryptionWrapper.cs`（`Array.Clear(passwordBytes, 0, ...)`、`NoAutoStaticsCleanup` の派生鍵キャッシュ）、`BasisContentKeyGrant`
- **確認できた事実** [V]:
  - Basis 自身がパスワードのバイト列を `Array.Clear` で消去している（＝メモリ残留を意識している）
  - 派生鍵を 512 エントリまでキャッシュする（**鍵がメモリに残る設計**でもある）
  - BEE の暗号文は CBC で MAC 無し。完全性は CRC 依存
- **推測・未確認事項** [P]: 鍵グラントの失効・ローテーション手順は未確認
- **実装への影響**: 仕様書 §7 の要件は満たせるが、「暗号化は DRM ではない」前提を明記する必要
- **推奨案**: `phase0/03-security-licensing.md` の方針を採用。特に「パスワードを Java 側に保持しない」「Native 内でゼロ化」「ログ紅葉（redaction）」の 3 点
- **残っている課題**: メモリダンプ対策の実効性評価（mlock / ゼロ化の限界）

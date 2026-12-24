# Phase 0 調査計画・方法・限界

## 1. 目的

仕様書 §15「Phase 0：調査・要件確定」および §17.4 に基づき、以下を確定させる。

- U-01〜U-20 の調査結果
- 設計上の決定が必要な項目の明示
- 仕様書 §17.4 が要求する 13 種類の提出物

**この Phase では実装コードを書かない。** 未解決事項を独断で決定しない。

## 2. 調査方法

| 対象 | 方法 | 信頼度 |
|---|---|---|
| BasisVR の仕様 | 公式ドキュメント `docs.basisvr.org` の該当ページを直接取得 | 高（一次） |
| BasisVR の実装 | GitHub API 経由で `BasisVR/Basis@developer` の**実ソースを取得して読む**（リポジトリは約1.7GBのため部分取得） | 最高（一次） |
| Minecraft / ローダー | 公式リリースノート・Minecraft Wiki・ローダー配布元の情報を Web 検索で確認 | 中〜高（二次中心） |
| Mod 互換（Iris/Sodium 等） | 各プロジェクトのリリース情報・Issue を Web 検索で確認 | 中（変動が速い） |
| OpenXR / OpenVR / SlimeVR | 公開リポジトリの構成を GitHub API で確認 | 中 |

**リポジトリ全体の clone は行っていない。** 1.68 GB あり、また本作業では BEE・暗号・ネットワーク
モジュールのみが必要だったため、GitHub Contents API で該当ファイルのみ取得した。
したがって「読んでいない部分」が存在する（§5）。

## 3. 実際に読んだ Basis のソース（証跡）

`BasisVR/Basis@developer` から取得して内容を確認したファイル:

```
Basis/Packages/com.basis.bundlemanagement/
  BasisBeeConstants.cs            ... ヘッダ長・上限値
  BasisEncryptionToData.cs        ... Section 復号→AssetBundle ロード、PSO サイドカー
  BasisEncryptionWrapper.cs       ... ★AES/PBKDF2/鍵グラント/並列復号の本体
  BasisBeeValidator.cs            ... 入力検証
  BasisBEEExtensionMeta.cs        ... キャッシュメタ（バージョンタグ）
  BasisBundleSection.cs           ... メモリ/ファイル両対応の Section 表現
  BasisIOManagement.cs            ... ★Range Request と取得シーケンス
  BasisLoadhandler.cs             ... ロード/アンロード
  BasisBeeManagement.cs           ... ロード統括・Generic 分岐
  BasisBeeKeyGrant.cs             ... 鍵グラント生成（salt ごとの鍵収集）
  BasisServerHostedBee.cs         ... サーバーホスト型 BEE
  BeeResult.cs
Basis/Packages/com.basis.sdk/Scripts/
  BasisBundleConnector.cs         ... ★Connector データモデル
  BasisSerialization.cs           ... ★Connector の JSON 形式
  BasisEncryptionWrapper.cs (SDK側) 
  BasisRemoteEncyptedBundle.cs    ... リモート識別子・バージョンタグ
Basis Server/BasisNetworkCore/Encryption/
  BasisCryptoHandshake.cs         ... ★X25519 + HKDF-SHA256
  BasisMessageCipher.cs           ... ★ChaCha20-Poly1305 / nonce 構成
  BasisReplayWindow.cs            ... リプレイ窓 1024
  BasisContentKeyProtocol.cs      ... ★コンテンツ鍵の要求/供与プロトコル
```

## 4. 調査結果の要約（詳細は各資料）

- BEE のバイナリ形式・暗号パラメータは**完全に判明**（`reference/bee-format.md`）
- Basis の P2P/サーバーリンク暗号は **X25519 + HKDF-SHA256 + ChaCha20-Poly1305**、カウンタ nonce、1024 窓 [V]
- BEE の鍵配布には**パスワード方式と鍵グラント方式の 2 系統**が存在 [V]
- Basis は LiteNetLib(UDP) 上で動作し、プロトコルバージョン不一致は接続拒否 [V]/[DOC]
- Minecraft 26.2 以降は Vulkan バックエンドが公式実装（実験的→26.4 で既定化予定）[REL]
- 26.1 以降 Java 25 必須・**難読化解除済み jar**（マッピング不要）[REL]

## 5. この調査の限界（正直な記載）

以下は**調査できていない**。確定事項として扱わない。

| 未実施 | 影響 | 対処 |
|---|---|---|
| 実 BEE ファイルでの復号検証 | 形式理解が実物と一致するかの最終確認が無い | Phase 1 冒頭でテストベクタを作る（U-04） |
| BasisVR クライアントの実行観測 | 挙動（IK/物理の実値）は未測定 | U-17 として継続 |
| Basis のアバター/IK/物理モジュールの精読 | 移植対象のアルゴリズムが未確定 | U-17。Phase 2 前に必須 |
| Basis のパケット定義（`Serializable/`, `Protocol/`）の精読 | パケット互換は未確定 | U-06 |
| Minecraft 各バージョンの実ビルド | Stonecutter 構成の実現性が未検証 | Phase 1 の最初の作業 |
| VR 実機（Quest3/SlimeVR）での検証 | 取得可否が未確認 | U-09/U-10/U-11 |

## 6. 次アクション（Phase 1 着手前に必要な承認）

`docs/decisions/README.md` の D-01〜D-09 のうち、**D-01 / D-04 / D-05 / D-06 は Phase 1 の設計を左右する**ため、
実装着手前に回答が必要。

# 0. これは一番最初の設計書であり、詳細な事柄や決定事項は個別に変更されてる場合があります  
理念はこれに従うべきですが、詳細な実装方針は既存のプロジェクトに従ってください  
**もし既存のプロジェクトが理念と離れすぎていた場合、新たな方針を示し人間の許可の元再実装してください**  



# BasisMC — Software Architecture & Development Specification

| 項目 | 内容 |
|---|---|
| Project Name | BasisVR for Minecraft |
| Mod Name | BasisVR for Minecraft |
| Mod ID | `basismc` |
| Base Package | `io.github.riiimc` |
| Example Mod Class | `io.github.riiimc.basismc.BasisMCMod` |
| Project Type | Minecraft Mod |
| Development Status | Research / Architecture |
| Primary Goal | BasisVRのアバター基盤をMinecraftへ忠実に移植する |

---

# 1. プロジェクトの目的

## 1.1. 概要

BasisMCは、BasisVRのアバターシステムをMinecraft上で実現するためのModである。

単なる3Dモデル表示ModやVRMプレイヤーモデルModではない。

BasisVRが提供するアバター基盤を可能な限り忠実にMinecraftへ持ち込むことを目的とする。

特に以下を重視する。

- VRトラッキング
- アバターの3Dモデル描画
- アバターのアニメーション・IK
- アバターの物理演算
- アバターのネットワーク同期
- 暗号化されたモデル配信
- BEE（Basis Encrypted Experience）
- モデルのライセンス・プライバシー保護
- アバターのロード・アンロード・キャッシュ管理

## 1.2. 解決したい問題

Minecraftには、プレイヤーの外見を3Dモデルで自由に変更するModが存在する。

しかし、モデルの配布・共有に関して、以下の問題がある。

- モデル制作者がオンラインゲームへのアップロードを許可していない。
- VN3ライセンスなどで利用条件が制限されている。
- 許可されていても、モデル自体が非公開である場合がある。
- 通常のモデル配布方式では、モデルデータの再配布を防ぎにくい。
- モデルのライセンス情報や利用条件を適切に扱えない場合がある。

BasisMCでは、BasisVRのBEEを中心とする暗号化モデル配信方式を活用する。

モデル制作者が許可した範囲でモデルを利用できる仕組みを提供し、モデルの無断配布や不必要な公開を抑制する。

## 1.3. 最重要原則

以下の原則をすべての設計・実装に適用する。

1. **BasisVRに忠実であること。**
2. **モデル制作者の権利とライセンスを保護すること。**
3. **VRトラッキングの正確性を重視すること。**
4. **高品質なアバター描画と描画性能を両立すること。**
5. **Native処理を積極的に利用すること。**
6. **Minecraftのバージョン・ローダー間で共通コードを最大限利用すること。**
7. **実装の簡略化を理由に重要な機能を削らないこと。**

---

# 2. 対応環境

## 2.1. Minecraft

以下のバージョン・ローダーを対象とする。

| Minecraft | Loader |
|---|---|
| 1.20.1 | Forge |
| 1.20.1 | Fabric |
| 1.21.1 | NeoForge |
| 1.21.1 | Fabric |
| 26.1.2 | NeoForge |
| 26.1.2 | Fabric |
| 26.4.1 | NeoForge |
| 26.4.1 | Fabric |

各バージョンの正式な開発環境、Java要件、ローダーAPI、ビルド方法は調査してから確定する。

## 2.2. VR Runtime

以下をサポート対象とする。

- OpenXR
- SteamVR / OpenVR

OpenXRとOpenVRの両方を利用できる構成を目指す。

特定のVR Runtimeを必須にしない。

## 2.3. VR機器・トラッキング

想定する機器：

- Meta Quest 3
- PCVR
- Virtual Desktop
- SlimeVR Full Body Trackers
- SteamVR対応トラッカー

特定の機器がなくても、利用可能な機能だけで動作できるようにする。

Vivecraftは必須依存にしない。

---

# 3. 技術方針

## 3.1. 使用言語

| 言語 | 主な用途 |
|---|---|
| Java | Minecraft・Loaderとの連携 |
| C++ | Native処理、描画、ネットワーク、暗号処理など |
| Rust | Native処理、ネットワーク、暗号処理、データ処理など |

C++とRustのどちらを採用するかは、機能ごとに適切なものを選択する。

必要に応じてC ABIを境界として利用する。

## 3.2. JavaとNativeの役割

BasisMCでは、JavaとNativeの役割を明確に分ける。

### Java側

Minecraftとの接続・連携を担当する。

- Mod初期化
- Minecraftライフサイクル管理
- Player・UUID管理
- ワールド情報の取得
- Minecraftイベントの処理
- Loader APIとの連携
- GUI・設定
- Minecraft側の描画フック
- Nativeへのデータ受け渡し
- Nativeリソースの管理

### Native側

Minecraftに依存しない重い処理や、Nativeで実装する必要がある処理を担当する。

- ネットワーク通信
- パケット処理
- 暗号化・復号
- BEE解析
- HTTP Range Request
- BEE Section取得
- BEE Section復号
- 整合性検証
- キャッシュ処理
- VR Runtimeとの連携
- トラッキングデータ処理
- IK・アニメーション処理
- 物理演算
- アバターの描画
- GPUリソース管理

これは固定的な言語制約ではなく、各処理の責務と性能を考慮した基本方針とする。

ただし、ネットワーク処理と暗号処理はNative側に実装することを必須要件とする。

## 3.3. Java / Native間の通信

JavaとNativeの間には、BasisMC専用の連携インターフェースを設計する。

JNIなどの適切な方式を調査し、採用する。

設計時には以下を考慮する。

- JavaからNativeへの呼び出し
- NativeからJavaへの呼び出し
- メモリ所有権
- バッファの共有・コピー
- スレッド安全性
- 非同期処理
- Nativeリソースの解放
- エラー伝播
- ABI互換性
- Nativeライブラリのロード・アンロード

高頻度処理ではJNIを大量に往復させない。

可能な限りバッチ化・共有バッファ・非同期処理を利用する。

## 3.4. Nativeの実装構成

C++とRustの相互運用を含め、BasisMC独自のNative構成を設計する。

以下を検討する。

- C++単独構成
- Rust単独構成
- C++とRustの併用
- C ABIによる相互接続
- JNIからのNative API呼び出し
- Native内部のモジュール分割
- クロスコンパイル
- 各OS向けバイナリ配布

Nativeの構成は、保守性・性能・ビルド容易性・対応OSを比較して決定する。

---

# 4. Stonecutterと共通コード

## 4.1. 基本方針

Stonecutterを使用し、Minecraftの各バージョンを管理する。

バージョン間・ローダー間の共通コードを最大限増やす。

同じ処理を各バージョン・各ローダーで重複実装することを避ける。

## 4.2. 共通化の方針

論理的に以下の層へ分ける。

- Common
- Minecraft Version Adapter
- Loader Adapter
- Native Interface
- VR Runtime
- Avatar System
- Rendering
- Networking
- BEE System

これは論理的な責務分離であり、Stonecutterの実際のソースセット構成・ディレクトリ構成は調査して決定する。

## 4.3. バージョン差異

MinecraftのAPI差異はVersion Adapterへ閉じ込める。

Loader固有のAPI差異はLoader Adapterへ閉じ込める。

共通コードからLoader固有APIを直接呼び出さない。

バージョン固有のMixinやイベント処理が必要な場合も、可能な限り共通インターフェースを介して利用する。

## 4.4. 目標

- 可能な限り単一の実装を全環境で利用する。
- バージョン固有コードを最小限にする。
- Loader固有コードを最小限にする。
- バージョン間で機能差を作らない。
- 共通コードの変更が全環境へ適切に反映される。
- 各環境のビルド・テストを独立して実行できる。

---

# 5. BasisVRとの関係

## 5.1. 基本方針

BasisVRは本プロジェクトの機能・挙動・仕様の基準となる。

BasisVRの公開ドキュメント、公開ソースコード、実際の挙動を調査する。

BasisVRの機能を独自の簡易仕様へ置き換えない。

ただし、BasisVRはUnity / C#を基盤とするため、Minecraft / Java / Nativeでそのまま動作するとは限らない。

したがって、以下を区別する。

- 既存仕様の互換実装
- アルゴリズムの移植
- プロトコルの移植
- データ形式の互換実装
- Minecraft環境向けのAdapter
- Minecraft向けに必要な独自拡張

コードをそのまま再利用できない場合でも、可能な限り元の仕様・挙動を維持する。

## 5.2. 調査対象

- BasisVRのアバター構造
- アバターのロード方式
- BEE
- BEE Connector
- BEE Section
- 暗号化・復号
- ネットワーク
- 認証
- Relay
- P2P
- Direct Connect
- IK
- 物理演算
- VRトラッキング
- モデルのメタデータ
- モデルのキャッシュ
- アンロード処理

---

# 6. BEE・アバター配信

## 6.1. BEEを中心とする設計

BEE（Basis Encrypted Experience）をアバター配信の中心形式とする。

通常のGLB・VRMファイルを直接配布するだけの方式に置き換えてはならない。

BEEの構造・暗号化・Section選択・配信方式を可能な限り維持する。

公式資料：

- https://docs.basisvr.org/en/docs/advanced/bee-files
- https://docs.basisvr.org/ja/docs/advanced/bee-files
- https://github.com/BasisVR/Basis

## 6.2. 確認済みのBEE仕様

公開資料から確認できている仕様：

- 先頭8バイトにConnectorの長さを格納する。
- Connectorは暗号化されたJSONデータ。
- Sectionは独立して暗号化される。
- AES-256を使用する。
- PBKDF2-HMAC-SHA1、10,000 iterationsを使用する仕様が公開されている。
- 16バイトのランダムSaltを使用する。
- 暗号化ブロックはSalt・IV・Ciphertextから構成される。
- HTTP Range Requestで必要な範囲を取得できる。
- Connectorを解析し、対象プラットフォームのSectionを選択する。
- CRC等による整合性検証を行う。
- 大きなSectionの並列復号に対応する。
- 暗号化されたBEEをローカルキャッシュできる。
- Generic GLB Sectionはフォールバックとして存在する。

上記は実際のBEE仕様と照合し、バイナリ構造・暗号パラメータ・データ順序を正確に実装する。

公開資料だけで確認できない詳細は推測しない。

## 6.3. Minecraft向けSection

Minecraft向けのSectionをどのように扱うかは未確定。

以下を調査する。

- Minecraft専用Platform IDの追加可能性
- Generic GLB Sectionの利用可能性
- BEEの既存SectionをMinecraft側で利用する方法
- Minecraft向けアセットの生成方法
- BEE生成ツールとの互換性
- BasisVRとの相互運用性
- 既存BEEとの後方互換性

BEEコンテナ全体を独自形式に置き換えない。

## 6.4. BEEの取得処理

基本的な処理フロー：

1. BEEのURLと必要な認証情報を取得する。
2. HTTP Range Requestで先頭8バイトを取得する。
3. Connectorの長さを解析する。
4. Connectorを取得する。
5. Connectorを復号する。
6. Connectorを解析する。
7. 利用可能なSectionを選択する。
8. 選択したSectionだけを取得する。
9. Sectionを復号する。
10. CRC等の整合性検証を行う。
11. アバターアセットをロードする。
12. 必要に応じて暗号化済みBEEをキャッシュする。

実際の処理順序・暗号方式・エラー処理はBasisVRの仕様に従う。

## 6.5. メモリ管理

以下は必ず調査する。

- BasisVRが実際に利用しているロードAPI
- 復号後のSectionの保持期間
- アバターが使用されなくなった際の解放タイミング
- AssetBundleの保持方法
- メッシュ・テクスチャの保持方法
- 複数アバター間のリソース共有
- GPUメモリの管理
- キャッシュの再利用条件

BasisVRが常時すべてのモデルをメモリ上に保持しているとは断定しない。

BasisMCでは、不要なアセットを解放できる設計にする。

ただしBasisVRと異なる挙動を採用する場合は、その理由と影響を記録する。

---

# 7. ライセンス・モデル保護

## 7.1. 目的

モデル制作者の権利を保護することを必須要件とする。

暗号化モデルの配信を実現するだけでなく、復号後のデータ・キャッシュ・利用方法も考慮する。

## 7.2. パスワード管理

BEEのパスワードが漏洩した場合の影響を考慮する。

必須要件：

- パスワードをログに出力しない。
- エラー情報に秘密情報を含めない。
- 通常の設定ファイルへ平文保存しない。
- JavaとNative間で秘密情報を不必要に複製しない。
- 不必要なメモリ保持を避ける。
- 使用後の秘密情報のメモリ消去を検討する。
- キャッシュは暗号化済みBEEを優先する。
- 復号済みデータの不要なディスク保存を避ける。

## 7.3. 脅威モデル

以下を想定する。

- URLの漏洩
- BEEパスワードの漏洩
- 認証情報の漏洩
- 不正なBEEファイル
- 改変されたConnector
- 改変されたSection
- 復号済みデータの抽出
- メモリダンプ
- キャッシュのコピー
- 不正な再配布

## 7.4. 暗号化の限界

暗号化は絶対的なDRMではない。

復号できる権限を持つユーザーが、メモリ解析などによってモデルデータを取得できる可能性は残る。

BEEのパスワードを管理する責任と、配信側・アプリケーション側が提供する保護機能の責任を区別する。

パスワード漏洩を完全に防ぐと約束してはならない。

一方で、アプリケーションが秘密情報を不用意に露出する設計も認めない。

## 7.5. ライセンス情報

Connectorに含まれる以下の情報を可能な限り維持する。

- 作者
- ライセンス
- クレジット
- 説明
- バージョン
- メタデータ
- サムネイル
- モデル統計情報

ライセンス条件に応じた利用制限・警告・確認機能を検討する。

ライセンス情報を無視してモデルをロードする設計にはしない。

---

# 8. VR Runtime・Tracking

## 8.1. Runtime構成

OpenXRとOpenVRのBackendを用意する。

両方のBackendが共通のTracking Interfaceへデータを渡す構成とする。

RuntimeごとのAPI差異をアバターシステムへ直接持ち込まない。

## 8.2. Tracking情報

以下を扱う。

- HMD
- 左コントローラー
- 右コントローラー
- 左手
- 右手
- 手指
- 左肘
- 右肘
- 腰
- 左足
- 右足
- 追加トラッカー

座標系・単位・回転表現・原点・ルームスケールを統一する。

## 8.3. SlimeVR

SlimeVR Full Body Trackingに対応する。

入力方式の候補：

1. SteamVR OpenVR Driver
2. OpenXR `XR_HTCX_vive_tracker_interaction`
3. VMC
4. OSC

SteamVR OpenVR Driver経由の取得を調査する。

SteamVRをOpenXR Runtimeとして利用する場合、`XR_HTCX_vive_tracker_interaction` によるトラッカー取得を調査する。

VDXRでSteamVRの仮想トラッカーを取得できるとは断定しない。

VMC / OSCはRuntime非依存の入力経路として検討する。

参考：

- https://github.com/SlimeVR/SlimeVR-Server
- https://github.com/SlimeVR/SlimeVR-OpenVR-Driver

## 8.4. Quest 3

Quest 3の機能を正確に区別する。

Quest 3には専用の視線追跡用ハードウェアがない。

Meta Movement SDKにはQuest 3での音声ベースの表情推定が存在するが、PCVR・Virtual Desktop経由でPC側のBasisMCが取得できるかは未確認。

PCVR経由で利用できる機能と、Quest本体上でのみ利用できる機能を区別する。

## 8.5. IK・アニメーション

BasisVRのアバターシステムを基準とする。

対象：

- 全身IK
- 手指アニメーション
- HMD・コントローラーからの姿勢推定
- トラッキング欠損時の補間
- ボーン制御
- アニメーションブレンド
- 身体姿勢の推定

BasisVRの実際のIK仕様を調査し、独自の簡易IKだけで代用しない。

---

# 9. Rendering

## 9.1. 基本方針

描画品質・描画性能・Minecraftとの統合を重視する。

特に以下を重要視する。

- 正確な3Dモデル描画
- アニメーション
- テクスチャ
- 透明描画
- 深度
- ワールドとの前後関係
- シャドウ
- ライティング
- VR描画
- Iris Shader Pack互換性

## 9.2. Render Thread外での描画

アバター描画をMinecraftのRender Thread以外で実行する構成を検討する。

ただし、Minecraftの描画コンテキストやGPUリソースを安全に共有できるかを調査する。

描画処理の分離と、Minecraftの描画パイプラインとの統合は別問題として扱う。

## 9.3. Vulkan

Native Vulkanによる描画を有力候補とする。

調査対象：

- Vulkan Instance / Device
- GPUリソース管理
- マルチスレッド描画
- Command Buffer
- OpenGLとの共有
- External Memory
- External Semaphore
- 深度バッファ
- 透明描画
- シャドウ
- VR左右眼描画
- Minecraftへの描画結果の合成

OpenGL/Vulkan Interopの参考：

https://github.com/nvpro-samples/gl_vk_simple_interop

Vulkanを利用すること自体を目的にせず、Minecraftとの描画統合を成立させることを重視する。

## 9.4. Iris Shader Pack

Iris Shader Packとの互換性を目指す。

独立したVulkan描画結果が、IrisのShader Packに自動的に統合されるわけではない。

以下を比較検証する。

### Minecraft / Iris描画パイプライン利用

- Entity描画パスへの統合
- 標準的なVertex Formatの利用
- Irisの描画パスとの連携
- 深度・影・透明度との整合性

### Native Vulkan独立描画

- 独立した描画ターゲット
- OpenGLとのリソース共有
- 深度バッファ共有
- 描画結果の合成
- IrisのShader Packとの連携方法

両方式のメリット・デメリットを比較する。

必要であれば描画Backendを分ける。

Shader Packごとに以下を検証する。

- Entity描画
- Shadow
- Depth
- Transparency
- Emissive
- PBR
- Fog
- VR描画

## 9.5. Super Resolution

Super Resolutionとの互換性を考慮する。

参考：

https://github.com/IReallyWantToSleep/superresolution

特に1.21.1でのOpenGL / Vulkan Interopを調査する。

Minecraftのメイン描画APIをVulkanへ置き換える方式と、OpenGLを維持しながらVulkanを補助処理に利用する方式を区別する。

調査対象：

- OpenGL / Vulkan共有
- Vulkan Compute
- アップスケーリング
- Iris連携
- Native描画との競合
- バージョンごとのBackend差異

Super Resolutionとの互換性のために、既存の最適化Modを削除することを前提にしない。

---

# 10. Networking

## 10.1. 基本方針

BasisVRのネットワーク方式を可能な限り忠実に再現する。

ネットワーク処理はNative側で実装する。

BasisVRの公開仕様を調査し、通信方式・パケット形式・暗号化・認証・Relayの挙動を把握する。

## 10.2. 調査対象

- LiteNetLib
- Reliable UDP
- UDP
- P2P
- Direct Connect
- NAT Traversal
- Relay
- LZ4
- Deflate
- ChaCha20-Poly1305
- パケットシリアライズ
- 接続確立
- 認証
- 再接続
- タイムアウト

BasisVRではP2P / Direct Connect経路にChaCha20-Poly1305による暗号化が存在する。

Relay経路も同じ暗号方式であるとは断定しない。

## 10.3. Native実装

BasisVRの通信仕様を確認したうえで、Native側に実装する。

LiteNetLibはC#実装であるため、Native側での互換実装・プロトコル移植の方法を調査する。

単に同じUDP方式を使うだけでBasisVR互換と判断しない。

## 10.4. Minecraftサーバー連携

以下の3モードをサポートする。

### Client Only

- クライアントのみで動作する。
- サーバーへMod固有データを送信しない。
- ローカルアバターとして動作する。

### Server Only

- サーバーにBasisMCを導入する。
- 対応クライアントのみを認識する。
- Vanillaクライアントは通常のプレイヤーとして扱う。
- VanillaクライアントへMod導入を要求しない。

### Client + Server

- クライアント・サーバー双方にBasisMCを導入する。
- 対応クライアント間でアバター同期を行う。
- Vanillaクライアントは通常のプレイヤーモデルを表示する。
- Vanillaクライアントを不必要に排除しない。

## 10.5. Capability Negotiation

Mod導入状況だけで判断しない。

接続時のCapability Negotiationを利用する。

- 対応機能
- プロトコルバージョン
- 利用可能な通信方式
- アバター同期の可否

これらを必要に応じて交換する。

Client Onlyモードでは、サーバーへBasisMC固有の通信を送信しない。

## 10.6. 通信セキュリティ

以下を実装要件とする。

- パケットサイズ制限
- 通信頻度制限
- シーケンス番号検証
- リプレイ対策
- 認証
- 不正パケット拒否
- 接続状態検証
- UUIDと接続の関連付け
- 送信元検証

クライアントから送られてきたUUID・位置情報などを無条件に信用しない。

---

# 11. Physics

BasisVRのアバター物理挙動を調査し、可能な限り再現する。

対象：

- Spring Bone
- Jiggle Physics
- Verlet Integration
- 衝突判定
- ボーン拘束
- 物理演算補間

Native側での物理演算を基本方針とする。

Minecraftのブロック・エンティティの衝突情報は、Minecraft側から必要な情報を取得してNativeへ渡す。

NativeからMinecraftワールドを直接操作しない。

BasisVRの実際の物理挙動と異なる実装を採用する場合は、差異を記録する。

---

# 12. Mod互換性

以下との互換性を考慮する。

- Iris
- Oculus
- Sodium
- Embeddium
- Super Resolution
- VulkanMod
- Voxy
- Roxy
- VR関連Mod
- Entity描画関連Mod

各Modとの互換性は、対象Minecraftバージョン・ローダー・Modバージョンごとに検証する。

互換性が未検証の組み合わせを対応済みと宣言しない。

---

# 13. 設定・ユーザーインターフェース

最低限、以下を設定できるようにする。

- VR機能の有効・無効
- OpenXR / OpenVRの選択
- Runtime自動検出
- Tracking Backend
- SlimeVR入力方式
- 描画Backend
- Native機能
- ネットワークモード
- BEEキャッシュ
- アバターのロード・アンロード
- デバッグ情報
- ログレベル

クライアント側で動作モードを手動選択できるようにする。

自動検出だけに依存しない。

---

# 14. CI / CD

## 14.1. GitHub Actions

GitHub Actionsを利用する。

Build成功だけで品質を判断しない。

全対象バージョン・ローダーのビルドと、各種テストを自動化する。

## 14.2. Build Test

以下を検証する。

- Javaコンパイル
- C++コンパイル
- Rustコンパイル
- Nativeリンク
- Nativeライブラリ生成
- 全対象バージョンのBuild
- 全対象ローダーのBuild
- 成果物の構成
- 成果物の依存関係

## 14.3. Unit Test

対象：

- BEE解析
- BEE暗号化・復号
- CRC・ハッシュ検証
- パケットシリアライズ
- パケットデシリアライズ
- 座標変換
- Trackingデータ変換
- Nativeメモリ管理
- エラー処理

## 14.4. GameTest

MinecraftのGameTestを利用する。

対象：

- Mod初期化
- ワールド読み込み
- ワールド終了
- プレイヤー接続・切断
- サーバー側Capability管理
- Vanillaクライアントとの共存
- アバター状態管理
- Native初期化・終了
- リソース解放

各バージョン・ローダーで利用可能なGameTest方式を調査する。

## 14.5. Client Smoke Test

実際にMinecraftクライアントを起動する。

対象：

- ゲーム起動
- Modロード
- Nativeライブラリロード
- 描画初期化
- ワールド読み込み
- アバター関連リソース初期化
- 終了処理

GUI・VRデバイスが必要なテストは、専用環境で実施する。

## 14.6. Native Test

- C++ Unit Test
- Rust Unit Test
- JNI境界テスト
- メモリリーク検査
- 不正入力テスト
- 暗号処理テスト
- 並列処理テスト
- ABI互換性テスト

## 14.7. CI運用

Pull Requestごとに可能な限り全テストを実行する。

実行できなかったテストを成功扱いにしない。

環境制約で実行できない場合は、未実行として明示する。

---

# 15. 開発フェーズ

## Phase 0：調査・要件確定

最初に実施する。

- BasisVR仕様調査
- BEE詳細調査
- BEE暗号仕様調査
- BEEロード・メモリ管理調査
- BasisVRネットワーク調査
- OpenXR / OpenVR調査
- SlimeVR連携調査
- Vulkan描画調査
- Iris互換性調査
- Super Resolution調査
- Minecraft各バージョン調査
- Loader API調査
- Native構成調査
- Stonecutter構成調査

未解決事項を整理し、アーキテクチャを確定する。

## Phase 1：開発基盤

- Gradle構成
- Stonecutter構成
- Common / Adapter構成
- Loader Adapter
- Version Adapter
- Java / Native連携基盤
- Nativeビルド環境
- GitHub Actions
- Unit Test
- GameTest
- Client Smoke Test

## Phase 2：VR・Tracking

- OpenXR Backend
- OpenVR Backend
- 共通Tracking API
- HMD取得
- コントローラー取得
- 手指情報取得
- SlimeVR連携
- 座標系統一
- IK

## Phase 3：BEE・Avatar

- BEE解析
- HTTP Range Request
- Connector解析
- Section選択
- Section復号
- 整合性検証
- 暗号化キャッシュ
- アバターのロード
- アンロード
- ライセンス情報管理

## Phase 4：Rendering

- アバター描画
- 描画Backend
- Vulkan Backend
- Minecraft描画との統合
- Iris対応
- VR描画
- 描画最適化

## Phase 5：Networking

- Native通信
- Capability Negotiation
- Client Only
- Server Only
- Client + Server
- アバター同期
- 暗号化・認証

## Phase 6：統合・最適化

- 全バージョン・ローダーの統合テスト
- VR環境での検証
- BEE互換性検証
- ライセンス保護検証
- Shader Pack互換性検証
- パフォーマンス測定
- リリース準備

---

# 16. 未解決事項

以下は調査が必要な項目である。

| ID | 項目 | 内容 |
|---|---|---|
| U-01 | BEE Loader | BasisVRの実際のロードAPI |
| U-02 | BEE Memory | 復号データ・AssetBundle・アセットの保持期間 |
| U-03 | BEE Extension | Minecraft向けSectionの構築方法 |
| U-04 | BEE Crypto | 暗号パラメータ・バイナリ構造の完全な照合 |
| U-05 | BEE Tooling | Minecraft向けBEE生成・配信方法 |
| U-06 | Networking | LiteNetLibの通信・パケット仕様 |
| U-07 | Relay | Relay通信の暗号化方式 |
| U-08 | Native Networking | Nativeによる互換実装の方法 |
| U-09 | VDXR | SteamVR仮想トラッカーの取得可否 |
| U-10 | VMC | SlimeVR VMC / OSCの詳細仕様 |
| U-11 | Quest 3 | Virtual Desktop経由の表情情報取得可否 |
| U-12 | Vulkan | OpenGLとの描画リソース共有 |
| U-13 | Iris | Shader Packの描画パスへの統合 |
| U-14 | Super Resolution | バージョンごとのOpenGL / Vulkan連携 |
| U-15 | Oculus | 1.20.1 ForgeでのShader Pack互換性 |
| U-16 | VR API | OpenXR / OpenVR共通API |
| U-17 | Physics | BasisVRのIK・物理挙動の移植 |
| U-18 | Stonecutter | 全バージョン・ローダーの共通化範囲 |
| U-19 | Native Build | OS・CPUアーキテクチャ別のビルド |
| U-20 | Security | パスワード漏洩・不正利用への対策 |

各項目について以下を記録する。

- 調査対象
- 公式資料
- ソースコード上の根拠
- 確認できた事実
- 推測・未確認事項
- 実装への影響
- 推奨案
- 残っている課題

---

# 17. Agent AIへの指示

## 17.1. 最優先ルール

BasisMCは、BasisVRのアバター基盤をMinecraftへ忠実に移植することを目的とした独立したプロジェクトである。

BasisVRの仕様を調査し、実現可能な限り忠実に再現する。

一般的なMinecraft Modの慣習に合わせるために、BasisVRの重要な仕様を簡略化しない。

## 17.2. 調査ルール

- 公式ドキュメントを優先する。
- 公開ソースコードを確認する。
- 実際のAPIを確認する。
- バージョンごとの差異を確認する。
- 推測でAPIや仕様を作らない。
- BasisVRとの互換性を確認する。
- 暗号方式を独自に簡略化しない。
- 未確認事項を確定事項として扱わない。
- 技術選定の根拠を残す。

## 17.3. 実装ルール

- Stonecutterによる共通化を最大限活用する。
- Loader固有コードをAdapterに分離する。
- Minecraft Version固有コードをAdapterに分離する。
- ネットワーク・暗号処理はNativeで実装する。
- Nativeリソースの所有権・寿命を厳密に管理する。
- JNI呼び出しのオーバーヘッドを考慮する。
- MinecraftワールドへNativeから直接アクセスしない。
- Vivecraftを必須依存にしない。
- 既存の最適化Modを削除する前提で設計しない。
- CIにBuild以外のテストも組み込む。

## 17.4. 作業開始時の制約

**現時点では、調査・設計フェーズを優先する。**

未解決事項を勝手に決定して実装へ進まないこと。

まずPhase 0を実施する。

U-01〜U-20について調査結果を提出し、設計上の決定が必要な項目を明示する。

その後、以下を提出する。

1. BasisVR仕様調査結果
2. BEE互換性調査結果
3. セキュリティ・ライセンス保護方針
4. Nativeアーキテクチャ案
5. Java / Native間の連携設計
6. Stonecutter構成案
7. 全バージョン・ローダーの共通化方針
8. VR Runtime構成案
9. Rendering構成案
10. Networking構成案
11. GitHub Actions構成案
12. ディレクトリ構成案
13. 実装フェーズと完了条件

重大な仕様変更が必要な場合は、変更理由・メリット・デメリットを提示する。

---

# 18. 参考資料

## BasisVR / BEE

- https://github.com/BasisVR/Basis
- https://docs.basisvr.org/
- https://docs.basisvr.org/en/docs/advanced/bee-files
- https://docs.basisvr.org/ja/docs/advanced/bee-files

## SlimeVR

- https://github.com/SlimeVR/SlimeVR-Server
- https://github.com/SlimeVR/SlimeVR-OpenVR-Driver

## Super Resolution

- https://github.com/IReallyWantToSleep/superresolution

## Vulkan

- https://github.com/nvpro-samples/gl_vk_simple_interop

## 開発基盤

- https://stonecutter.kikugie.dev/
- https://docs.github.com/actions

---

# 最終目標

BasisVRのアバター・VRトラッキング・モデル配信・ネットワーク・ライセンス保護の仕組みを、Minecraftの複数バージョン・複数ローダーで可能な限り忠実に再現する。

**BasisMCは単なる3DアバターModではない。BasisVRのアバター基盤をMinecraft上で実現するための独立したプロジェクトである。**
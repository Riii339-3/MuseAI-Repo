# BEE バイナリ仕様（BasisMC 参照実装用）

BasisMC が Native 側でバイト単位の互換実装を行うための仕様書。

**この文書の情報源**は次の2つであり、推測は含まない。

1. 公開ドキュメント <https://docs.basisvr.org/en/docs/advanced/bee-files>（以下 `[DOC]`）
2. Basis 本体ソースコード `BasisVR/Basis` ブランチ `developer`（以下 `[SRC]`）

検証マーカー: **[V]** ソース/ドキュメントで直接確認済み / **[P]** 部分的に確認 / **[U]** 未確認 / **[A]** 設計上の決定が必要。

> 注: [SRC] は本調査時点（2026-12-24）の `developer` ブランチで確認した。Basis は活発に変更されるため、
> 実装着手時に再確認すること（`docs/phase0/05-open-questions.md` の U-04 を参照）。

---

## 1. 全体レイアウト（リモート配信される `.bee`）

```
offset 0                            8
├──────────────┬────────────────────┬──────────────────┬──────────┬─────────
│ header       │ Connector block    │ Section 1        │ Section2 │ ...
│ Int64 LE     │ 暗号化ブロック      │ 暗号化ブロック    │          │
│ =connectorLen│ (connectorLen byte)│ (EndByte[0] byte)│          │
└──────────────┴────────────────────┴──────────────────┴──────────┴─────────
```

- ヘッダは **8 バイト・リトルエンディアン Int64**、値は「暗号化された Connector ブロックの長さ」。[V]
  - `[SRC] Basis/Packages/com.basis.bundlemanagement/BasisBeeConstants.cs`: `RemoteHeaderSize = 8`
  - `[SRC] BasisIOManagement.cs`: `ReadInt64LittleEndian(headerRes.Value.Data)` で読み出し
- 読み出しレンジは `0..7`、Connector は `8..(8+connectorLen-1)`。[V] `BasisIOManagement.DownloadBEEEx`
- Section は Connector の直後から**隙間なく**並び、順序は `BasisBundleGenerated[]` の並び順と一致する。[V]
- 各 Section の開始位置は「直前のブロックの終端 + 1」で決まる。ファイル中にオフセット表は無い。[V]

```
connectorEndInclusive = 8 + connectorLength - 1
section[i].start = (i == 0 ? connectorEndInclusive : section[i-1].end) + 1
section[i].length = connector[i].EndByte        // 暗号化後のバイト数
section[i].end  = section[i].start + section[i].length - 1
```

- `EndByte` は**暗号化された** Section の長さ（salt+IV+ciphertext を含む）。復号後の長さではない。[V]
  （`DownloadBEEEx` はこの長さぶんだけ取得し、そのまま復号関数へ渡す）

### 1.1 ディスクキャッシュ上の `.bee` は別形式

| 形式 | ヘッダ | 用途 |
|---|---|---|
| リモート | Int64 LE (8 byte) | HTTP 配信される原本 |
| ローカルキャッシュ | **Int32 LE (4 byte)** | ダウンロード後に書き出されるキャッシュ |

- `[SRC] BasisBeeConstants.cs`: `DiskHeaderSize = 4`
- キャッシュは「自プラットフォームの Section だけ」を含む再構成ファイルである。[V]
  （`DownloadBEEEx` は Connector + 選択 Section のみを書き出す）

→ **BasisMC のキャッシュ設計では両形式を区別する必要がある。** キャッシュから読むときに 8 バイトヘッダを
仮定すると壊れる。

**さらに重要な性質（テストベクタ作成時に発見）**: キャッシュには**選択された 1 つの Section しか入っていない**が、
Connector には**全プラットフォームの Section が列挙されたまま**である。したがって
**キャッシュ単体では「どの Section が入っているか自己記述できない」。**
Basis はこの情報を `.BME` メタの `DownloadedPlatform` とファイル名（`GetBeeCacheFilePath(..., cachePlatform)`）に
持たせている。
→ BasisMC も**キャッシュキーにプラットフォームを含める**こと。
`tests/vectors/README.md` に検証手順を記載。

### 1.2 サイズ上限（実装時に同じ防御を入れる）

`[SRC] BasisBeeConstants.cs` [V]

| 定数 | 値 | 意味 |
|---|---|---|
| `RemoteHeaderSize` | 8 | リモートヘッダ長 |
| `DiskHeaderSize` | 4 | キャッシュヘッダ長 |
| `MaxConnectorBytes` | 64 MiB | Connector 長の上限 |
| `MaxSectionBytes` | 4 GiB | Section 長の上限 |
| `MaxPlaintextBytes` | 2,147,483,591 (`0x7FFFFFC7`) | 単一 Section 復号後の上限（.NET の byte[] 上限由来） |

---

## 2. 暗号化ブロック

Connector と各 Section は**独立に**暗号化される。1 ブロックの構造は固定である。[V] `[DOC]` + `[SRC] BasisEncryptionWrapper.cs`

```
┌────────────┬───────────┬──────────────────────────────────┐
│ salt 16 B  │ IV 16 B   │ ciphertext (AES-256-CBC/PKCS7)   │
└────────────┴───────────┴──────────────────────────────────┘
```

| 項目 | 値 | 根拠 |
|---|---|---|
| Salt | 16 byte, 乱数（ブロックごとに独立） | `SaltSize = 16` [V] |
| IV | 16 byte, 乱数（ブロックごとに独立） | `IvSize = 16` [V] |
| 鍵長 | 32 byte (AES-256) | `KeySize = 32` [V] |
| 鍵導出 | PBKDF2-HMAC-SHA1、10,000 iterations、パスワードは **UTF-8** バイト列 | `IterationSize = 10000`、`Encoding.UTF8.GetBytes(password)` [V] |
| 暗号モード | **AES-256-CBC** | `aes.Mode = CipherMode.CBC` [V] |
| パディング | **PKCS7** | `aes.Padding = PaddingMode.PKCS7` [V] |

**重要**: ドキュメントには「AES-256」としか書かれていないが、実装は CBC + PKCS7 である。

**検証注記（2026-12-29, [V]）**: 上記の PKCS7 は **Section ごと・Connector ごとの暗号ブロック単位**で適用される。
根拠（Basis `881ebff4e6dd`）:
- `Packages/com.basis.sdk/Scripts/BasisEncryptionWrapper.cs` の `DecryptStreamInternalAsync`: `aes.Mode = CBC`, `aes.Padding = PKCS7`、ブロック先頭の salt16 + IV16 を読む。
- 同ファイルの並列経路（`DecryptParallelAsync`、ブロック長 > 4 MiB）は、**最後のチャンクのみ `PaddingMode.PKCS7`**、それ以外は `PaddingMode.None` で復号する（`aes.Padding = last ? PKCS7 : None`）。
- `Packages/com.basis.bundlemanagement/BasisIOManagement.cs` の `DownloadBEEEx`: Section ごとに `Range` 取得し、`DecryptSection` で個別に復号する。

**ブロック単位で PKCS7 が成立つ**ため、「全体を 1 本の CBC として見ると末尾にパディングが無い」という観測は、ブロック境界を無視した解析の結果であり、仕様の反証にはならない。
（旧ハンドオフの「実ファイルは PKCS7 が付かない」という記述は誤り。修正済み。）
GCM 等の AEAD ではない。この点は独自解釈せず実装すること。[V]

### 2.1 並列復号（大きな Section）

`[SRC] BasisEncryptionWrapper.cs` の `ParallelDecryptChunkCount` / `DecryptChunk` / `DecryptParallelAsync` [V]

- 対象: 暗号文長が 4 MiB 以上、かつ 16 の倍数、かつ上限以内
- チャンク数: `clamp(CPU/2, 1, 8)`、1 チャンク最低 1 MiB、**16 バイトブロック境界で分割**
- 先頭以外のチャンクは `start-16` から読み、直前の暗号文ブロックを IV として使う（CBC 連鎖）
- 最終チャンクのみ PKCS7 パディング除去、それ以外は `PaddingMode.None`
- 読み出しバッファ 1 MiB

→ これは CBC の標準的な部分復号であり、**形式上の互換性は「全体を CBC で復号した結果」と同一**。
BasisMC 側は並列化の方法を自由に選べる（同じ平文が出ればよい）。

### 2.2 鍵グラント（content key grant）— パスワード以外の鍵供給経路 [V]

`BasisEncryptionWrapper.cs` の `DeriveKeyPbkdf2Sha1` は、パスワード文字列が次の制御文字で始まる場合に
**PBKDF2 を行わず**、別経路の鍵を使う。

| 接頭辞 | 意味 |
|---|---|
| `\u0001basis-keyreq-v1:` | 「鍵はまだ受信していない」プレースホルダ（復号すると `CryptographicException`） |
| `\u0001basis-keys-v1:` + Base64 | 鍵グラント本体。salt ごとの AES 鍵を直接持つ |

グラントのバイナリ形式:

```
u16 LE count  (1..64)
count × { salt[16], key[32] }
```

- 長さは `2 + count*48` でなければ不正（`IsValidGrant`）
- 復号時は「ブロック先頭の salt」と一致するエントリの `key` をそのまま AES 鍵として使う
- 一致する salt が無い場合は「このコンテンツのこの部分の鍵を持っていない」エラー

→ これは BasisVR が**ライセンス／アクセス制御**をパスワード配布なしで行うための仕組みである。
BasisMC のモデル保護設計（`docs/phase0/04-security-licensing.md`）はこれを基準に据える。

### 2.3 完全性について（重要な事実）

- CBC には MAC が無く、暗号文は**認証されていない**。
- 実装上の整合性検証は Connector 内の `AssetBundleCRC`（uint）と `AssetBundleHash`（string）に依存する。
- しかも `AssetBundleCRC` は Basis 側コードでは検証されず、Unity の
  `AssetBundle.LoadFromMemoryAsync(byte[], crc)` に渡されて Unity が検証する。[V]
  `[SRC] BasisEncryptionToData.GenerateBundleFromFile`
- さらに Connector 自体（復号後 JSON）には CRC/署名が無い。[V]

→ **BasisMC は Unity を持たないため、CRC 検証を自前で実装する必要がある。**
→ Minecraft 向け Section には自前の完全性フィールドが必要になる。[A] 決定事項 D-01 を参照。
→ 詳細な脅威分析は `docs/phase0/04-security-licensing.md` §3。

---

## 3. Connector（復号後の平文）

- UTF-8 の JSON。[V]
- **トップレベルはラッパー形式** `{"Value": { ...BasisBundleConnector... }}`。[V]
  - `[SRC] BasisSerialization.SerializeValue` が `JsonUtility.ToJson(new Wrapper<T>{Value=value})` で生成
  - 読み出しは Newtonsoft.Json（`JsonTextReader`）で `Wrapper<T>` に復元
  - `Vector3` は `{"x":..,"y":..,"z":..}`、UnityEngine.Object 型フィールドは読み捨て（null）
- 書き込み側は `JsonUtility` なので、**フィールド名は C# のフィールド名そのまま**。

### 3.1 `BasisBundleConnector` のフィールド [V]

`[SRC] Basis/Packages/com.basis.sdk/Scripts/BasisBundleConnector.cs`

| フィールド | 型 | 内容 |
|---|---|---|
| `UniqueVersion` | string | ビルド ID。毎ビルドで変わる |
| `BasisBundleDescription` | object | 下記 |
| `BasisBundleGenerated` | array | Section 表 |
| `ImageBase64` | string | サムネイル |
| `FarLodBase64` | string | 遠距離 LOD（アバターのみ、null 可） |
| `DateOfCreation` | string | `DateTime.UtcNow.ToString("o")` |
| `Bounds` | object | コンテンツの大きさ |
| `MetaData` | object | 統計・種別 |

`BasisBundleDescription`: `AssetBundleName`, `AssetBundleDescription`, `AssetBundleIcon`（Texture2D → 読込時 null）,
`Tags[]`, `ContentGroupId`, `Authorship { Author, Contact, License, Credits }`

`MetaData`: `TrianglesCount`, `MaterialCount`, `BonesCount`, `TextureMemoryBytes`, `GraphicsPipeline`,
`ContentKind`, `PropSpawn`, `ComponentNames[]`

### 3.2 `BasisBundleGenerated`（Section エントリ）[V]

| フィールド | 型 | 内容 |
|---|---|---|
| `FormatVersion` | int | 現行 `1` |
| `AssetMode` | string | `Scene` / `GameObject` / `GLTF` |
| `AssetToLoadName` | string | 読み込む prefab/scene 名 |
| `AssetBundleCRC` | uint | 復号後 AssetBundle の CRC |
| `AssetBundleHash` | string | ハッシュ |
| `IsEncrypted` | bool | 既定 true |
| `Password` | string | この Section 用パスワード（**平文で入り得る**） |
| `Platform` | string | `StandaloneWindows64` / `Android` / `Generic` など |
| `EndByte` | long | **暗号化された** Section 長 |
| `AssetBundleEndByte` | long | Section 先頭から AssetBundle が終わる位置（0 なら Section 全体） |
| `GraphicsStatePayloads` | array | PSO プリウォーム用サイドカーの位置 |
| `GraphicsAPIs` | string[] | `Direct3D11` / `Vulkan` 等 |
| `GenericAvatarDataJson` | string | Generic(GLTF) Section のみ。リグ・表情の配線情報 |

> `Password` フィールドが Connector に存在することに注意（[V]）。Basis は通常 `UnlockPassword`
> （読み込み要求側が持つ値）を使うが、**Connector にパスワードが埋め込まれた BEE も表現可能**である。
> BasisMC は「Connector 内の Password を信用して自動解錠する」設計にしてはならない。
> （ログ出力・メタデータ UI への露出も禁止） → `docs/phase0/04-security-licensing.md` §4

### 3.3 プラットフォーム選択規則 [V]

`[SRC] BasisBundleConnector.GetPlatform` / `PlatformMatch`

**実機確認（2026-12-29, CI `bee` 手動実行, 結果コードのみ）**: Connector の復号と読み取り、全 Section の PKCS7 復号、
Generic（glTF）Section の GLB 読み取りがいずれも OK。Generic の GLB は**宣言長の後ろに追加データ（サイドカー）**を持つ
（`GlbModel` は宣言長までを GLB として読む）。

- `Platform` は Unity の `BuildTarget` 名 → `RuntimePlatform` 集合へマップされる
  （例 `StandaloneWindows64` → {WindowsEditor, WindowsPlayer, WindowsServer}）
- 完全一致する Section が優先。
- 一致が無い場合のみ、`Platform == "Generic"` の **最初の** Section へフォールバック（中身は暗号化 `.glb` の想定）。
  判定は `Platform` だけで行い、`AssetMode` は見ない（Basis `DownloadBEEEx` の `IsGenericBundle` と `genericStart < 0` に一致、2026-12-29 確認 [V]）。
- **未知の `Platform` 値は単に「一致しない」として読み飛ばされる。** [V]

→ これが BasisMC にとって決定的に重要: **`Platform` に新しい値（例 `"Minecraft"`）を追加しても、
既存 Basis クライアントはその Section を無視するだけ**で壊れない。後方互換に追加できる。[V]
→ 決定事項 D-01 の根拠。

---

## 4. 取得シーケンス（実装すべき順序）

`[SRC] BasisIOManagement.DownloadBEEEx` に一致させる。[V]

1. `Range: bytes=0-7` で 8 バイト取得。**206 以外（200）は失敗扱い**（"Host must support HTTP range requests"）。
2. `connectorLength` を Int64 LE で読む。`<=0` または `>64MiB` は失敗。
3. `Range: bytes=8-(8+len-1)` で Connector 取得。長さ不一致は失敗。
4. Connector を復号 → JSON パース。失敗時は「復号失敗」と「JSON 不正」を区別して記録（ただし**外部へ詳細を出さない**）。
5. Section 表を走査し、自プラットフォームの Section のレンジを計算。
6. 該当 Section **のみ**を Range 取得。長さ不一致は失敗。
7. 復号 → 整合性検証 → ロード。
8. キャッシュ書き出し（Int32 ヘッダ形式、Connector + 選択 Section のみ）。

補足 [V]:
- 同一プラットフォームに複数一致した場合、走査は最後まで続き、**最後に一致した Section が採用される**（後勝ち）。
  Basis の `DownloadBEEEx` は一致するたびに取得して上書きし、`// Do not break` とコメントされている。
  → BasisMC の実装は**全走査で最後の一致の添字を決めてから、その Section の Range だけを取得する**。
  取得は 1 回で済み、採用 Section は Basis と一致する。（旧記述「最初の一致のみ取得」は採用結果が変わるため誤りで、修正済み。）
- Generic フォールバック候補は走査中に覚えておき、プラットフォーム一致が 1 つも無かった場合のみ取得する。
- バリデータ（ETag / Last-Modified）はヘッダ取得時のレスポンスから取得し、再検証に使う。

---

## 5. BasisMC 実装時の注意（差分）

| 項目 | Basis | BasisMC | 理由 |
|---|---|---|---|
| Section の実体 | Unity AssetBundle | Minecraft 用アセット（D-01 で決定） | Unity 非依存 |
| CRC 検証 | Unity 任せ | 自前実装必須 | Unity 不在 |
| 復号後データの保持 | `byte[]` を AssetBundle ロードに渡す | GPU バッファへ転送後、平文を速やかに破棄 | メモリダンプ対策 |
| キャッシュ | 暗号化 `.bee` を優先 | 同じ（平文キャッシュ禁止） | 仕様 §7.2 |
| 並列復号 | CPU/2、最大8 | 同方針（Native 側スレッドプール） | 性能 |

---

## 6. 未確定・要確認（この文書の限界）

- `[U]` `BasisBundleGenerated.Password` が実際の BEE で常に空なのか、値が入るのか。
- `[U]` `AssetBundleHash` のハッシュアルゴリズム（Unity の AssetBundle manifest 由来と推測されるが未確認）。
- `[P]` `Bounds` / `PropSpawn` / `BasisComponentName` の正確な JSON 形（クラス定義は SDK 内に分散）。
- `[U]` 実 BEE ファイルでの検証（**テストベクタが無い**）。→ 最優先の作業項目。
- `[U]` Connector の JSON に将来バージョン識別子が入るか（現在は `FormatVersion` が Section 単位のみ）。

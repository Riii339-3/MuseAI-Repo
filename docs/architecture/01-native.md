# Native アーキテクチャ案（提出物 4）

仕様書 §3.1〜3.4 への回答。**言語選定の根拠を残す**（仕様書 §17.2「技術選定の根拠を残す」）。

---

## 1. 結論

**Rust を主言語とし、C++ を必要な箇所だけに限定する。**

```
┌───────────────────────────────────────────────────────────┐
│ Java (Minecraft / Loader)                                  │
│   ↑ JNI（ハンドル + 共有バッファ + 非同期コールバック）      │
├───────────────────────────────────────────────────────────┤
│ basismc-native  (Rust, cdylib)                             │
│   ├── core      : ハンドル管理・エラー・ログ・設定          │
│   ├── bee       : BEE パース・AES-CBC・PBKDF2・鍵グラント    │
│   ├── http      : Range 取得・再検証・キャッシュ            │
│   ├── net       : トランスポート・X25519/HKDF/ChaCha20      │
│   ├── track     : OpenXR/OpenVR/VMC 入力の正規化            │
│   ├── anim      : IK・アニメーション・物理                  │
│   └── gpu       : (任意) Vulkan                              │
└───────────────────────────────────────────────────────────┘
         │ C ABI（extern "C", 安定）
         ▼
   ┌───────────────────────┐
   │ C++ が必要な箇所のみ   │
   │  - OpenVR SDK (C++ ヘッダ主体) │
   │  - ベンダ固有 SDK      │
   └───────────────────────┘
```

---

## 2. 言語選定の比較

| 観点 | Rust 単独 | C++ 単独 | C++ + Rust |
|---|---|---|---|
| メモリ安全性（攻撃面） | ◎ 所有権で保証。`unsafe` を禁止できる | △ 手動。BEE パーサは攻撃対象 | ○ 境界を絞れば◎ |
| 暗号ライブラリ | ◎ `aes`, `pbkdf2`, `chacha20poly1305`, `x25519-dalek`, `sha2`, `hkdf`（RustCrypto）が成熟 | ○ OpenSSL/BoringSSL 依存が重い | ◎ |
| HTTP/TLS | ◎ `hyper` + `rustls`（純 Rust、クロスコンパイル容易） | △ curl/OpenSSL のビルドが重い | ◎ |
| JNI | ○ `jni` クレート | ◎ 実績豊富 | ○ |
| OpenXR | ○ `openxr` クレート | ◎ 公式 SDK + `openxr_loader` | ○（Rust 側） |
| OpenVR | △ `openvr` クレートは保守が緩やか | ◎ 公式 SDK が C++ ヘッダ | ◎（C++ 側） |
| Vulkan | ◎ `ash`（生バインディング） | ◎ Vulkan-Hpp | ◎ |
| クロスコンパイル | ◎ `cargo build --target`。ツールチェーン追加が容易 | △ ツールチェーン・CRT の持ち込みが重い | ○ |
| ビルド再現性 | ◎ `Cargo.lock` | △ 依存の版管理が緩い | ○ |
| 人材・保守 | ○ | ○ | △ 境界の保守コスト |

### 2.1 なぜ C++ 単独にしないか

- BEE パーサは**外部入力（攻撃者が用意できるファイル）を扱う**。ここでのメモリ安全性は
  セキュリティ要件（仕様書 §7.3「不正な BEE ファイル」）に直結する
- Rust なら「パーサ crate に `unsafe` を持ち込まない」ことを CI で機械的に強制できる
  （`#![forbid(unsafe_code)]` を該当 crate に付ける）

### 2.2 なぜ C++ を完全に排除しないか

- **OpenVR（SteamVR）の SDK は C++ ヘッダが一次配布物**。Rust バインディングは第三者が保守しており、
  仕様書 §2.2「特定の VR Runtime を必須にしない」を満たすためには公式 SDK に到達できる経路を確保したい
- ベンダ固有 SDK（将来の追加トラッカー等）が C++ のみで提供される可能性がある

→ **C++ は「薄いアダプタ」に限定する。** ビジネスロジックは置かない。

---

## 3. C ABI 境界の設計

C++ と Rust の境界は **`extern "C"` のみ**。C++ の型・例外・STL を境界に持ち込まない。

```c
// basismc_vr_abi.h  (C++ 実装側 / Rust から呼ぶ)
typedef struct {
    uint32_t device_id;
    uint32_t role;              // 0=HMD 1=LCtrl 2=RCtrl 3=HandL ... 
    float    position[3];       // meters, +Y up, right-handed (契約は §5)
    float    orientation[4];    // quaternion xyzw
    uint8_t  valid;
    uint8_t  _pad[3];
} bmc_pose_t;

int32_t bmc_openvr_init(void);
int32_t bmc_openvr_poll(bmc_pose_t* out, uint32_t capacity, uint32_t* out_count);
void    bmc_openvr_shutdown(void);
```

- 戻り値は `int32_t` のエラーコード（例外を跨がせない）
- 配列は**呼び出し側が確保**（所有権を境界で移さない）
- 文字列は `const char*` + 長さ。Rust 側で即座にコピー

> **重要**: この ABI は `basismc-native` の**内部**境界である。Java からは直接叩かない。
> Java が見るのは JNI のみ（`02-java-native-bridge.md`）。

---

## 4. モジュール構成と責務

| crate | 責務 | `unsafe` | 依存の要点 |
|---|---|---|---|
| `bmc-core` | ハンドル表、エラー型、ログ紅葉、設定 | 禁止 | `thiserror`, `secrecy`, `zeroize` |
| `bmc-bee` | BEE パース、鍵導出、復号、CRC | **禁止** | `aes`, `cbc`, `pbkdf2`, `sha1`, `crc32fast` |
| `bmc-http` | Range 取得、ETag 再検証、キャッシュ | 禁止 | `hyper`, `rustls`, `tokio` |
| `bmc-net` | UDP トランスポート、ハンドシェイク、パケット暗号 | 最小 | `x25519-dalek`, `hkdf`, `chacha20poly1305`, `tokio` |
| `bmc-track` | OpenXR/OpenVR/VMC の正規化 | 最小 | `openxr` |
| `bmc-anim` | IK、骨格、物理 | 禁止 | 純 Rust |
| `bmc-gpu` | (任意) Vulkan 描画 | 許容 | `ash` |
| `bmc-jni` | JNI エクスポート | **許容（ここだけ）** | `jni` |
| `bmc-cpp-bridge` | C++ アダプタのリンク | — | `cc` クレート |

**`unsafe` ポリシー**: `bmc-bee` / `bmc-http` / `bmc-core` / `bmc-anim` は `#![forbid(unsafe_code)]`。
`bmc-jni` / `bmc-gpu` / `bmc-track` のみ許可し、**CI で `cargo geiger` により監査**する。

---

## 5. スレッドモデル

```
[Java: Render thread]      ─┐
[Java: Server thread]      ─┼─ JNI 呼び出し（短時間で返る）
[Java: Worker]             ─┘
                            │
[bmc-jni]  ── コマンドキュー（ロックフリー or Mutex+Condvar）
                            │
┌───────────────────────────┴────────────────────────────┐
│ Rust ランタイム (tokio, N ワーカー)                      │
│  ├─ io   : HTTP / ネットワーク（非同期）                 │
│  ├─ cpu  : 復号・IK・物理（rayon プール）                │
│  └─ vr   : VR ポーリング（専用スレッド、固定レート）      │
└────────────────────────────────────────────────────────┘
```

- **JNI 呼び出しは「コマンド投入」だけ**にして、重い処理は Rust 側で完了させる
- 結果は「共有バッファ + 完了フラグ」または Java へのコールバックで返す
- VR ポーリングは**固定レートの専用スレッド**（Minecraft のフレームレートに引きずられない）

---

## 6. クロスコンパイルと配布

| ターゲット | トリプル | 優先度 |
|---|---|---|
| Windows x86_64 | `x86_64-pc-windows-msvc` | 必須 |
| Linux x86_64 | `x86_64-unknown-linux-gnu` | 必須 |
| macOS arm64 | `aarch64-apple-darwin` | 必須 |
| macOS x86_64 | `x86_64-apple-darwin` | 必須 |
| Windows aarch64 | `aarch64-pc-windows-msvc` | 需要を見て |
| Linux aarch64 | `aarch64-unknown-linux-gnu` | 需要を見て |

- 配布物は **jar 内にネイティブライブラリを同梱**する（`META-INF/basismc/<os>-<arch>/libbasismc_native.so|dll|dylib`）
- 展開は起動時に一時ディレクトリへ（読み取り専用の mods ディレクトリを汚さない）
- ハッシュ検証してから `System.load`

> Minecraft 本体は Java の `--enable-native-access` 制約（Java 22+ の警告）に注意。
> 26.x は Java 25 なので、`System.load` は引き続き動作するが、将来的な制約に備えて
> ロード経路を 1 箇所に集約する。

---

## 7. Native ライブラリのバージョン整合

- jar のバージョンとネイティブのバージョンを**起動時に照合**する（`bmc_abi_version()`）
- 不一致は「Native 初期化失敗」として明示的にエラー表示し、**サイレントに機能を落とさない**
  （仕様書 §14.7「実行できなかったテストを成功扱いにしない」の精神）

---

## 8. 決定事項（承認済み）

- **D-03 承認**: Rust 主言語 + C++ 限定アダプタ。
- **D-05 承認**: VR Runtime 連携は Native 側。
- **D-04 承認**: 描画は Minecraft の Entity パイプラインに載せる。
  → **`bmc-gpu` crate は作らない**（将来の再検討対象として記録）。`04-rendering.md` 参照。

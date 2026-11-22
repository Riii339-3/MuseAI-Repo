# Muse Runtime

自分専用の Android スクリプト・ランタイム。設計書 [`docs/DESIGN.md`](docs/DESIGN.md) が唯一の仕様です。

- スプレッドシート / GAS / 通信路は非信頼。**承認済みバイト列と完全一致する JS だけを実行**します。
- `api_id → Tier` は `BridgeRegistry` が唯一の情報源。承認済み API だけを `Muse` に注入します。
- Tier 0 は自動承認、Tier 1/2 は端末認証による承認、実行直前にハッシュ + Keystore MAC を再検証します。

## 実装状況

- [x] **P0 ビルド基盤** — CI 緑、署名済み APK / テスト・lint レポートを artifact 出力
- [ ] P1 コア型と DB
- [ ] P2 セキュリティコア
- [ ] P3 ブリッジとエンジン
- [ ] P4 同期とバス
- [ ] P5 常駐と生存
- [ ] P6 UI
- [ ] P7 仕上げ（GAS サンプル、Tier0/1/2 サンプルスクリプト）

## ビルド

```bash
# ローカル（JDK 17 が必要）
./gradlew testDebugUnitTest lintDebug assembleRelease
```

CI は `.github/workflows/build-apk.yml`。詳細は [`docs/BUILD-ENV.md`](docs/BUILD-ENV.md)。

### 署名用 Secrets（Repository Settings → Secrets and variables → Actions）

| Secret | 内容 |
| --- | --- |
| `KEYSTORE_BASE64` | keystore の Base64（`base64 -w0 muse-release.jks`） |
| `KEYSTORE_PASSWORD` | keystore パスワード |
| `KEY_ALIAS` | 鍵エイリアス |
| `KEY_PASSWORD` | 鍵パスワード |

未登録の場合は debug 署名で APK を出力し、警告を残します（設計書 §1.6 の暫定動作）。
**署名鍵は一度作ったら変えないでください**（更新インストール時の署名一致と、承認 MAC 鍵の整合のため）。

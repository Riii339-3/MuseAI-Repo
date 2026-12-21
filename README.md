# Create Nuclear Tech

Minecraft **1.21.1** / NeoForge **21.1.219** / **Create 6.0.10** 向けの核工業アドオン。
HBM's Nuclear Tech Mod の題材を Create の文法 (回転動力 SU・流体・Basin・Mechanical Crafter) で
再解釈したもので、**独自の FE/HE エネルギー網は持ちません**。エネルギーはすべて SU です。

```
鉱石 → 粉砕 → 硫酸/黄ケーキ → UF6 → ガス遠心分離カスケード → 濃縮ウラン
                                                      ↓
         ZIRNOX / シカゴパイル / RBMK ── 蒸気(3段階) ── Steam Turbine ── SU
                                                      ↓
                                       放射性廃棄物・プルトニウム・シュラビジウム
```

- ModID: `createnucleartech`
- パッケージ: `io.github.riiimc.createnucleartech`
- 必須: Create `[6.0.10,6.1.0)`
- ライセンス: MIT

## 主な要素

| 分類 | 内容 |
| --- | --- |
| 資源 | ウラン / 蛍石 / 硫黄 / 鉛 の鉱石、鋼・黒鉛・鉛・デッシュ・シュラビジウム |
| 化学 | 硫酸 (流体)、イエローケーキ、UF6 / PuF6、重水、三重水素 |
| 機械 | 動力遠心分離機、ガス遠心分離機、蒸気タービン、RTG |
| 原子炉 | ZIRNOX (単体)、シカゴパイル (3x3x3 黒鉛)、RBMK (モジュラー) |
| 放射線 | RAD 蓄積・症状・ハザードスーツ・ガイガーカウンター・ラッドアウェイ・除染シャワー |
| 兵器 | 爆薬 → MK-I / MK-II → カスタムニューク (核 / 熱核 / シュラビジウム) |

設計方針・フェーズ計画は [docs/DESIGN.md](docs/DESIGN.md)、実装メモは [docs/PHASES.md](docs/PHASES.md)。

## 状態

`./gradlew build` / セルフテスト 15 項目 / GameTest 6 件 / クライアントスモーク 84 アイテム・43 ブロック・
43 blockstate がすべて CI で緑。検証で見つかったバグの一覧は
[docs/PHASES.md](docs/PHASES.md#検証で見つかったバグ2026-12-の一斉点検)。

## 検証

```bash
python3 tools/validate.py                       # 静的検査（数秒）
./gradlew runGameTestServer                     # GameTest
CNT_SELFTEST=1 ./gradlew runServer              # セルフテスト（実サーバで全部）
CNT_SMOKE=1 xvfb-run ./gradlew runClient        # クライアントスモーク
```

詳細は [docs/PHASES.md](docs/PHASES.md#検証スタック)。

## ビルド

```bash
./gradlew build          # build/libs/createnucleartech-<version>.jar
```

CI (GitHub Actions) は push ごとに `compileJava` → `build` を実行し、JSON の構文も検証します。

## 開発用アセット生成

テクスチャ・モデル・レシピ・タグ・ワールドジェン・言語ファイルは Python で生成しています。

```bash
python3 tools/gen_assets.py   # 16x16 textures, models, blockstates (Pillow が必要)
python3 tools/gen_data.py     # recipes, tags, worldgen, lang
```

## クレジット

HBM's Nuclear Tech Mod へのオマージュですが、コード・アセットの流用はありません。
「Create Nuclear」は別作者の別 Mod であり、本 Mod とは無関係です。

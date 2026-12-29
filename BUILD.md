# BasisMC のビルド方法（初心者向け）

## まず大事なこと

**7 つの環境を全部ビルドする必要はありません。** 普段試すだけなら、
**「Minecraft 1.21.1 + Fabric」だけ**で十分です。

| やりたいこと | 必要な Java | コマンド |
|---|---|---|
| 1.21.1 Fabric 版の jar を作る | JDK 21 | `:fabric:1.21.1:build` |
| 開発用 Minecraft を起動して試す | JDK 21 | `:fabric:1.21.1:runClient` |
| 1.21.1 NeoForge 版の jar を作る | JDK 21 | `:neoforge:1.21.1:build` |
| core ライブラリだけをテストする | JDK 17（ツールチェーン） | `core/` で `gradlew build` |
| 全部の環境をまとめて作る | JDK 17 / 21 / 25 | 下の「全環境」参照 |

Gradle 本体を別にインストールする必要はありません。各フォルダの
`gradlew.bat`（Windows）/ `gradlew`（macOS・Linux）が自動で取得します。

---

## 1. 準備（最初に一度だけ）

1. **JDK 21** をインストールする（Gradle の実行に Java 21 以上が必要です）。

   - Windows: `winget install EclipseAdoptium.Temurin.21.JDK`
   - macOS: `brew install --cask temurin@21`
   - Linux: SDKMAN などで `21` を入れる

2. 確認する。`21` 系と表示されればOKです。

   ```text
   java -version
   ```

   別のバージョンの Java も入っている場合は、`JAVA_HOME` を JDK 21 に合わせてください。
   Windows（PowerShell）の例:

   ```powershell
   $env:JAVA_HOME = "C:\Program Files\Eclipse Adoptium\jdk-21.0.x"
   $env:PATH = "$env:JAVA_HOME\bin;$env:PATH"
   java -version
   ```

3. 補足: 26.x 系のビルドには **JDK 25**、1.20.1 と `core` 単体のビルドには
   **JDK 17** も必要です（最初は無くて構いません）。mc ツリーには
   foojay リゾルバが入っているので、Gradle が不足分のツールチェーンを
   自動ダウンロードできることもあります。

## 2. いちばん簡単なビルド（1.21.1 Fabric の jar）

Windows（PowerShell / コマンドプロンプト）:

```powershell
cd mc\tree-main
.\gradlew.bat :fabric:1.21.1:build
```

macOS / Linux:

```bash
cd mc/tree-main
./gradlew :fabric:1.21.1:build
```

できあがりはここです。

```text
mc/tree-main/fabric/versions/1.21.1/build/libs/basismc-fabric-0.0.1+1.21.1.jar
```

同じフォルダには似た名前の jar が複数出ます。**使うのはサフィックスの無いもの
（上のファイル）だけ**です。

| ファイル | 中身 | 使い道 |
|---|---|---|
| `basismc-fabric-0.0.1+1.21.1.jar` | 全部入り（配布用） | ✅ これを使う |
| `...-raw.jar` | Fabric 側だけの未完成品 | ❌ 使わない |
| `...-dev-shadow.jar` | 開発用の中間ファイル | ❌ 使わない |
| `...-sources.jar` | ソースコードのみ | ❌ 使わない |

中身を確認したいときは:

```powershell
# Windows（mc\tree-main の中で）
jar tf fabric\versions\1.21.1\build\libs\basismc-fabric-0.0.1+1.21.1.jar | findstr /C:.class
```

`fabric.mod.json` や `.class` ファイルがたくさん出れば成功です。
初回は Minecraft 本体や依存のダウンロードが入るため、数分〜十数分かかります。

## 3. jar を作らずにゲーム内で試す（開発実行）

```powershell
# Windows（mc\tree-main の中で）
.\gradlew.bat :fabric:1.21.1:runClient
```

```bash
# macOS / Linux（mc/tree-main の中で）
./gradlew :fabric:1.21.1:runClient
```

Minecraft が起動したら、タイトル画面左下の
「**BasisMC: BEEを開く…**」ボタンから BEE ファイルを選んで試せます。

## 4. 実際の Minecraft に jar を入れる場合

次の 3 つが別途必要です（jar 単体では動きません）。

- Fabric Loader（1.21.1 用）
- Fabric API（1.21.1 用）
- Architectury API（1.21.1 用）

## 5. NeoForge 版（1.21.1）

```powershell
cd mc\tree-main
.\gradlew.bat :neoforge:1.21.1:build
```

出力先: `mc/tree-main/neoforge/versions/1.21.1/build/libs/basismc-neoforge-0.0.1+1.21.1.jar`

## 6. core だけ / Rust だけ（任意）

```powershell
cd core
.\gradlew.bat build
```

```bash
cd native
cargo test --workspace --all-targets   # rustup で Rust を入れておく
```

補足: 通常の Mod jar のビルドでは、`native/dist` が無ければ
「ネイティブライブラリなし（スキップ）」とログに出て、同梱されません。
現在の GUI からの BEE 読み込み・描画は Java 側の実装なので、
**試すだけなら Rust は無くて構いません**。
全 OS 向けネイティブ同梱の完全な配布 jar は CI が作っています。

## 7. 全環境を作る（上級者向け）

```powershell
# tree-main（1.21.1 + 26.1.2、JDK 21 と 25 が必要）
cd mc\tree-main
.\gradlew.bat collectJars        # 結果は mc\tree-main\build\libs に集まります

# legacy（1.20.1、JDK 21 で実行し JDK 17 ツールチェーンでコンパイル）
cd ..\tree-legacy
.\gradlew.bat :fabric:1.20.1:build :forge:1.20.1:build

# 26.4.1（JDK 25、Fabric のみ）
cd ..\tree-2641
.\gradlew.bat :fabric:26.4.1:build
```

macOS / Linux では `.\gradlew.bat` を `./gradlew` に置き換えてください。

## 8. よくある失敗

- **`java -version` が 21 にならない**  
  `JAVA_HOME` と `PATH` を JDK 21 に合わせ直してください。
  Stonecutter の都合で、Gradle の実行自体に Java 21 以上が必要です
  （1.20.1 のビルドでも同様です）。

- **`gradle` コマンドが見つからない**  
  システムの Gradle は使いません。`gradlew.bat` / `gradlew` を使ってください。

- **`Could not resolve` や 429 エラーで落ちる**  
  依存ダウンロードの一時的な失敗です。少し時間をおいて再実行してください
  （CI でもリトライしています）。

- **Linux で `./gradlew` が実行できない**  
  `chmod +x gradlew` を実行してください。

- **jar の中に `MANIFEST.MF` しか無い**  
  ほとんどの場合は、サフィックス無しの配布用 jar ではなく
  `-raw.jar` などを開いています。上の表で正しいファイルを確認してください。
  それでも中身が空なら、次を試してください。

  ```powershell
  cd mc\tree-main
  .\gradlew.bat :fabric:1.21.1:releaseJar
  ```

  または、配布用 jar だけを集めるタスクで作り直せます
  （結果は `mc\tree-main\build\libs\` に入ります）。

  ```powershell
  .\gradlew.bat collectJars
  ```

  まだ空なら、`fabric\versions\1.21.1\build\libs` の中身（ファイル名とサイズ）を
  開発者に共有してください。原因の切り分けに使います。

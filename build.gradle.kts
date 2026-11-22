// ASSUMPTION: バージョン番号は gradle/libs.versions.toml にだけ書く。ここでは書かない。
// ASSUMPTION: ルートではプラグインを apply false で宣言し、適用は app モジュールで行う。
// ASSUMPTION: serialization プラグインは同期JSONの正規化で使うため、ルートで宣言だけしておく。

plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.kotlin.android) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.ksp) apply false
}

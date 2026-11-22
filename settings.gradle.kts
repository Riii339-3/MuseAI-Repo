// ASSUMPTION: リポジトリ名は設計書§1.3の muse-runtime とする。
// ASSUMPTION: リポジトリ宣言は settings 側に集約し、各モジュールでは追加しない。
// ASSUMPTION: プラグイン取得元に gradlePluginPortal を含める。

pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "muse-runtime"
include(":app")

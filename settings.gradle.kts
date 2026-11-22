// ASSUMPTION: 設計書 §1.3 のとおり単一モジュール `app` 構成とする。
// ASSUMPTION: リポジトリ宣言は google() / mavenCentral() / gradlePluginPortal() の3つに限定し、
//             追加のリポジトリ（社内ミラー等）は設けない（供給網を増やさない）。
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

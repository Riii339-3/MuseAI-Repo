// ASSUMPTION: パッケージ名は設計書 §1.3 のとおり `app.muse.runtime`。
// ASSUMPTION: ソースは `src/main/kotlin` に置くため、AGP にソースセットを明示的に追加する。
// ASSUMPTION: 署名設定は設計書 §1.6 のとおり CI の環境変数から受け取る（BuildConfig は禁止のため
//             buildConfig を無効化し、BuildConfig への秘匿値埋め込み経路を作らない）。
// ASSUMPTION: versionCode は github.run_number、versionName はタグまたは日付を CI が環境変数で渡す。
//             ローカルビルド時は 1 / "0.1.0-local" にフォールバックする。
// ASSUMPTION: Room の exportSchema=true に伴い app/schemas を KSP 引数として指定する（設計書 §2）。
plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
}

android {
    namespace = "app.muse.runtime"
    compileSdk = libs.versions.compileSdk.get().toInt()

    defaultConfig {
        applicationId = "app.muse.runtime"
        minSdk = libs.versions.minSdk.get().toInt()
        targetSdk = libs.versions.targetSdk.get().toInt()

        versionCode = (System.getenv("MUSE_VERSION_CODE") ?: "1").toInt()
        versionName = System.getenv("MUSE_VERSION_NAME") ?: "0.1.0-local"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        // CI でのみ keystore を復元して署名する。存在しない場合は debug 署名にフォールバックする
        // （設計書 §1.6 のシークレット未登録時の暫定動作。詳細は build-apk.yml のコメント参照）。
        create("release") {
            val storePath = System.getenv("MUSE_KEYSTORE_PATH")
            if (!storePath.isNullOrBlank()) {
                storeFile = file(storePath)
                storePassword = System.getenv("MUSE_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("MUSE_KEY_ALIAS")
                keyPassword = System.getenv("MUSE_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            val hasKeystore = !System.getenv("MUSE_KEYSTORE_PATH").isNullOrBlank()
            signingConfig = if (hasKeystore) {
                signingConfigs.getByName("release")
            } else {
                signingConfigs.getByName("debug")
            }
        }
        debug {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        // 秘匿値（GAS URL・共有シークレット）の埋め込み経路を作らない（設計書 §1.6）
        buildConfig = false
    }

    sourceSets.getByName("main").kotlin.srcDir("src/main/kotlin")
    sourceSets.getByName("test").kotlin.srcDir("src/test/kotlin")

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }

    lint {
        // lint の失敗はビルド失敗として扱う（要件 (b)）
        abortOnError = true
        checkReleaseBuilds = true
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

ksp {
    // Room スキーマ JSON をモジュール配下に出力（設計書 §2）
    arg("room.schemaLocation", "$projectDir/schemas")
    arg("room.generateKotlin", "true")
}

dependencies {
    // Room（KSP）
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)

    // Compose
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.activity.compose)

    // 常駐・永続・端末認証
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.biometric)

    // JS エンジン（設計書 §1.2 ◎ 1.0.15）
    implementation(libs.quickjs.kt)

    // 非同期・JSON・HTTP
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.okhttp)

    // テスト（設計書 §4.7）
    testImplementation(libs.junit4)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.androidx.room.testing)
    androidTestImplementation(libs.androidx.test.junit)
    androidTestImplementation(libs.androidx.test.core)
}

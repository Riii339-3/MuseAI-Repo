# Muse Runtime R8 / ProGuard ルール（設計書 §1.1）
#
# 方針:
#  - 難読化は有効。ただし以下はエントリポイント・リフレクション・ネイティブ連携のため保持する。
#  - kotlinx.serialization / Room / QuickJS-KT は付属の consumer rules に依存するが、
#    リフレクション経路の取りこぼしを避けるため最小限の明示ルールを置く。

# --- Kotlin メタデータ（リフレクションを使わないが、Kotlin 標準の警告抑止） ---
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.**

# --- kotlinx.serialization ---
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class app.muse.runtime.**$$serializer { *; }
-keepclassmembers class app.muse.runtime.** {
    *** Companion;
    kotlinx.serialization.KSerializer serializer(...);
}

# --- Room（生成コードはモジュール内にあるため通常は保持不要だが、KSP 生成物名を固定） ---
-keep class * extends androidx.room.RoomDatabase { <init>(); }
-dontwarn androidx.room.paging.**

# --- QuickJS-KT / JNI ---
# quickjs-kt は JNI バインディングを含む。ネイティブから参照されるクラス名・メソッド名を保持する。
# FACT-CHECK-NEEDED: 正確な JNI クラス一覧は P3 で quickjs-kt のソースを確認し、必要なら絞り込む。
-keepclasseswithmembernames,includedescriptorclasses class * {
    native <methods>;
}
-keep class io.github.dokar3.quickjs.** { *; }
-dontwarn io.github.dokar3.quickjs.**

# --- OkHttp / Okio ---
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**

# --- 診断情報: 行番号は難読化後も残す（クラッシュ調査用。コード全文は含まれない） ---
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

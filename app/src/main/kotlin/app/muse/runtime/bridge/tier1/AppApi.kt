// ASSUMPTION: 設計書 §3.4 の app.* を実装する。
//   launch: packageName 形式検証、denylist（自アプリ・アクセシビリティ設定・デバイス管理）は拒否。
//           uri は https または対象アプリのディープリンクのみ。バックグラウンド起動制限に掛かる場合は
//           フルスクリーンインテント通知を経由し、失敗時は E_OS_RESTRICTED。
//   openUrl: https のみ。
//   isInstalled: <queries>（LAUNCHER）で可視な範囲のみ。QUERY_ALL_PACKAGES は使わない。
// ASSUMPTION: 「フルスクリーンインテント通知」は P5 の Notifier に [PendingLaunchNotifier] として委譲する。
// ASSUMPTION: denylist は [PackageDenylist]（P5 の a11y denylist と同一ソース）を使う。
package app.muse.runtime.bridge.tier1

import android.content.Context
import android.content.Intent
import android.net.Uri
import app.muse.runtime.bridge.ApiDescriptor
import app.muse.runtime.bridge.ArgSchema
import app.muse.runtime.bridge.ArgSpec
import app.muse.runtime.bridge.ArgType
import app.muse.runtime.bridge.JsArgs
import app.muse.runtime.bridge.MuseError
import app.muse.runtime.core.Tier
import java.util.concurrent.ConcurrentHashMap

/**
 * 起動してはいけないパッケージの判定（設計書 §3.4 app.launch / §3.5 a11y の denylist）。
 *
 * INV-9 と共通の単一情報源。P5 でユーザー設定（金融・決済アプリ）を追加できる。
 */
interface PackageDenylist {
    fun isDenied(packageName: String): Boolean
}

/**
 * 自アプリと主要な危険パッケージを拒否する既定実装。
 */
class DefaultPackageDenylist(
    private val selfPackage: String,
    private val userDenied: () -> Set<String> = { emptySet() },
) : PackageDenylist {

    override fun isDenied(packageName: String): Boolean {
        val pkg = packageName.lowercase()
        if (pkg == selfPackage.lowercase()) return true
        if (pkg in SYSTEM_CRITICAL) return true
        return userDenied().any { it.equals(pkg, ignoreCase = true) }
    }

    private companion object {
        /** 設定・デバイス管理・アクセシビリティ設定・インストーラ。 */
        val SYSTEM_CRITICAL = setOf(
            "com.android.settings",
            "com.android.settings.intelligence",
            "com.google.android.settings",
            "com.android.packageinstaller",
            "com.google.android.packageinstaller",
            "com.android.permissioncontroller",
            "com.google.android.permissioncontroller",
            "com.android.vending",
        )
    }
}

/**
 * バックグラウンド起動制限の回避（フルスクリーンインテント通知）。
 */
interface PendingLaunchNotifier {
    /**
     * @return 通知を出せた場合は true（ユーザーがタップして起動する）
     */
    fun notifyPendingLaunch(ctx: app.muse.runtime.engine.ExecutionContext, packageName: String, uri: String?): Boolean
}

/**
 * app.* （設計書 §3.4、Tier 1）。
 */
object AppApi {

    private val PACKAGE_PATTERN = Regex("^[a-zA-Z][a-zA-Z0-9_]*(\\.[a-zA-Z][a-zA-Z0-9_]*)+$")
    private val APP_CACHE = ConcurrentHashMap<String, Boolean>()

    fun descriptors(
        context: Context,
        denylist: PackageDenylist,
        notifier: PendingLaunchNotifier,
    ): List<ApiDescriptor> {
        val app = context.applicationContext
        return listOf(
            ApiDescriptor(
                apiId = "app.launch",
                tier = Tier.ELEVATED,
                isAsync = true,
                argSchema = ArgSchema(
                    listOf(
                        ArgSpec("packageName", ArgType.STRING, maxChars = 255),
                        ArgSpec("options", ArgType.OBJECT, required = false),
                    ),
                ),
                rateLimit = null,
                androidPermissions = emptySet(),
                handler = { ctx, args ->
                    val reader = JsArgs.Reader(args)
                    val packageName = reader.string(0, "packageName", maxChars = 255) ?: ""
                    if (!PACKAGE_PATTERN.matches(packageName)) throw MuseError.invalidArg("invalid package name")
                    if (denylist.isDenied(packageName)) throw MuseError.permissionDenied("package is denied")
                    val options = reader.objectMap(1, "options", required = false).orEmpty()
                    val uri = when (val raw = options["uri"]) {
                        null -> null
                        is String -> {
                            if (!raw.startsWith("https://")) throw MuseError.invalidArg("uri must be https")
                            raw
                        }
                        else -> throw MuseError.invalidArg("uri must be a string")
                    }
                    launch(app, ctx, packageName, uri, notifier)
                },
            ),
            ApiDescriptor(
                apiId = "app.openUrl",
                tier = Tier.ELEVATED,
                isAsync = true,
                argSchema = ArgSchema(listOf(ArgSpec("url", ArgType.STRING, maxChars = 2048))),
                rateLimit = null,
                androidPermissions = emptySet(),
                handler = { ctx, args ->
                    val url = JsArgs.Reader(args).string(0, "url", maxChars = 2048) ?: ""
                    if (!url.startsWith("https://")) throw MuseError.invalidArg("url must be https")
                    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    val started = runCatching { app.startActivity(intent) }.isSuccess
                    if (!started && !notifier.notifyPendingLaunch(ctx, BROWSER_PLACEHOLDER, url)) {
                        throw MuseError.osRestricted("background activity start is restricted")
                    }
                    mapOf("opened" to true)
                },
            ),
            ApiDescriptor(
                apiId = "app.isInstalled",
                tier = Tier.ELEVATED,
                isAsync = true,
                argSchema = ArgSchema(listOf(ArgSpec("packageName", ArgType.STRING, maxChars = 255))),
                rateLimit = null,
                androidPermissions = emptySet(),
                handler = { _, args ->
                    val packageName = JsArgs.Reader(args).string(0, "packageName", maxChars = 255) ?: ""
                    if (!PACKAGE_PATTERN.matches(packageName)) throw MuseError.invalidArg("invalid package name")
                    if (denylist.isDenied(packageName)) throw MuseError.permissionDenied("package is denied")
                    APP_CACHE.getOrPut(packageName) { isInstalled(app, packageName) }
                },
            ),
        )
    }

    /** ブラウザ（openUrl の通知経路で使うダミー識別子）。 */
    private const val BROWSER_PLACEHOLDER = ""

    private fun isInstalled(context: Context, packageName: String): Boolean =
        runCatching { context.packageManager.getPackageInfo(packageName, 0) }.isSuccess

    private suspend fun launch(
        context: Context,
        ctx: app.muse.runtime.engine.ExecutionContext,
        packageName: String,
        uri: String?,
        notifier: PendingLaunchNotifier,
    ): Map<String, Any?> {
        val intent = context.packageManager.getLaunchIntentForPackage(packageName)
            ?: throw MuseError.notFound("package has no launcher activity")
        if (uri != null) intent.data = Uri.parse(uri)
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val started = runCatching { context.startActivity(intent) }.isSuccess
        if (!started) {
            // バックグラウンドからのアクティビティ起動は OS が拒否する。通知経由を試す。
            if (!notifier.notifyPendingLaunch(ctx, packageName, uri)) {
                throw MuseError.osRestricted("background activity start is restricted")
            }
            return mapOf("launched" to false)
        }
        return mapOf("launched" to true)
    }
}

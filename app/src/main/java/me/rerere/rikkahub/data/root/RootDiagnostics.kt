package me.rerere.rikkahub.data.root

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.util.Log

/**
 * Keep-alive diagnostics for long-running root PTY sessions.
 *
 * The actual foreground service and WakeLock live in RootPtyForegroundService. This object only
 * reports/opens system configuration pages; it never changes a system setting without an explicit
 * user action.
 */
object RootDiagnostics {
    private const val TAG = "RootDiagnostics"

    const val PHANTOM_ADB_COMMAND =
        "adb shell device_config put activity_manager max_phantom_processes 2147483647\n" +
            "adb shell settings put global settings_enable_monitor_phantom_procs false"

    private const val PHANTOM_QUERY_COMMAND =
        "MAX=\$(/system/bin/device_config get activity_manager max_phantom_processes 2>/dev/null); " +
            "MONITOR=\$(/system/bin/settings get global settings_enable_monitor_phantom_procs 2>/dev/null); " +
            "printf 'max=%s\\nmonitor=%s\\n' \"\$MAX\" \"\$MONITOR\""

    private const val PHANTOM_REMOVE_COMMAND =
        "/system/bin/device_config put activity_manager max_phantom_processes 2147483647; " +
            "MAX_EXIT=\$?; /system/bin/settings put global settings_enable_monitor_phantom_procs false; " +
            "MONITOR_EXIT=\$?; if [ \"\$MAX_EXIT\" -eq 0 ] || [ \"\$MONITOR_EXIT\" -eq 0 ]; then exit 0; else exit 1; fi"

    data class PhantomLimitStatus(
        val state: PhantomLimitState,
        val maxPhantomProcesses: Long? = null,
        val monitoringEnabled: Boolean? = null,
        val details: String = "",
    )

    enum class PhantomLimitState {
        REMOVED,
        ACTIVE,
        UNSUPPORTED,
        UNAVAILABLE,
    }

    fun isIgnoringBatteryOptimizations(context: Context): Boolean =
        context.getSystemService(PowerManager::class.java)
            ?.isIgnoringBatteryOptimizations(context.packageName) == true

    fun requestIgnoreBatteryOptimizations(context: Context): Boolean = runCatching {
        context.startActivity(
            Intent(
                Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                Uri.parse("package:${context.packageName}"),
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
        true
    }.onFailure { Log.w(TAG, "Unable to open battery optimization settings", it) }
        .getOrDefault(false)

    fun openAppDetails(context: Context): Boolean = runCatching {
        context.startActivity(
            Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:${context.packageName}"),
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
        true
    }.onFailure { Log.w(TAG, "Unable to open app details", it) }
        .getOrDefault(false)

    /** Human-readable OEM label, or null when this is not a known restrictive ROM. */
    fun romLabel(): String? = when (brand()) {
        RomBrand.XIAOMI -> "小米 / Redmi / POCO"
        RomBrand.HUAWEI -> "华为"
        RomBrand.HONOR -> "荣耀"
        RomBrand.OPPO -> "OPPO / realme / 一加"
        RomBrand.VIVO -> "vivo / iQOO"
        RomBrand.MEIZU -> "魅族"
        RomBrand.SAMSUNG -> "三星"
        RomBrand.OTHER -> null
    }

    /** Open the OEM autostart page, falling back to the system app-details page. */
    fun openAutostartSettings(context: Context): Boolean {
        val specs = when (brand()) {
            RomBrand.XIAOMI -> listOf(
                Spec("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"),
                Spec(
                    "com.miui.securitycenter",
                    "com.miui.permcenter.permissions.PermissionsEditorActivity",
                    "extra_pkgname"
                ),
            )
            RomBrand.HUAWEI -> listOf(
                Spec("com.huawei.systemmanager", "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity"),
                Spec(
                    "com.huawei.systemmanager",
                    "com.huawei.systemmanager.appcontrol.activity.StartupAppControlActivity"
                ),
            )
            RomBrand.HONOR -> listOf(
                Spec(
                    "com.hihonor.systemmanager",
                    "com.hihonor.systemmanager.startupmgr.ui.StartupNormalAppListActivity"
                ),
            )
            RomBrand.OPPO -> listOf(
                Spec("com.coloros.safecenter", "com.coloros.safecenter.permission.startup.StartupAppListActivity"),
                Spec("com.oppo.safe", "com.oppo.safe.permission.startup.StartupAppListActivity"),
                Spec("com.coloros.safecenter", "com.coloros.safecenter.startupapp.StartupAppListActivity"),
            )
            RomBrand.VIVO -> listOf(
                Spec("com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.BgStartUpManagerActivity"),
                Spec("com.iqoo.secure", "com.iqoo.secure.ui.phoneoptimize.BgStartUpManager"),
            )
            RomBrand.MEIZU -> listOf(
                Spec("com.meizu.safe", "com.meizu.safe.permission.SmartBGActivity"),
                Spec("com.meizu.safe", "com.meizu.safe.security.AppSecActivity"),
            )
            RomBrand.SAMSUNG, RomBrand.OTHER -> emptyList()
        }
        for (spec in specs) {
            val intent = Intent().apply {
                component = ComponentName(spec.packageName, spec.className)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                spec.extraKey?.let { putExtra(it, context.packageName) }
            }
            val resolved = runCatching { context.packageManager.resolveActivity(intent, 0) }.getOrNull()
            if (resolved?.activityInfo?.exported == false) continue
            if (runCatching { context.startActivity(intent) }.isSuccess) return true
        }
        return openAppDetails(context)
    }

    suspend fun queryPhantomLimit(): PhantomLimitStatus {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            return PhantomLimitStatus(
                state = PhantomLimitState.UNSUPPORTED,
                details = "Android 12 以下没有 Phantom Process 限制。",
            )
        }
        val result = RootShell.exec(PHANTOM_QUERY_COMMAND, 5_000)
        if (!result.ok) {
            return PhantomLimitStatus(
                state = PhantomLimitState.UNAVAILABLE,
                details = result.stderr.trim().ifBlank { result.stdout.trim() }
                    .ifBlank { "无法读取系统限制，需要 root 权限。" },
            )
        }
        val values = parse(result.stdout)
        val max = values["max"]?.toLongOrNull()
        val monitor = when (values["monitor"]?.lowercase()) {
            "true", "1" -> true
            "false", "0" -> false
            else -> null
        }
        val removed = (max != null && max >= Int.MAX_VALUE.toLong()) || monitor == false
        return PhantomLimitStatus(
            state = if (removed) PhantomLimitState.REMOVED else PhantomLimitState.ACTIVE,
            maxPhantomProcesses = max,
            monitoringEnabled = monitor,
            details = buildString {
                append("最大幽灵进程数：")
                append(max?.toString() ?: "系统默认（通常为 32）")
                append("\n幽灵进程监控：")
                append(
                    when (monitor) {
                        true -> "开启"
                        false -> "关闭"
                        null -> "系统默认（开启）"
                    }
                )
            },
        )
    }

    suspend fun removePhantomLimit(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true
        val result = RootShell.exec(PHANTOM_REMOVE_COMMAND, 10_000)
        return result.ok
    }

    private fun parse(stdout: String): Map<String, String> =
        stdout.lineSequence()
            .mapNotNull { line ->
                val index = line.indexOf('=')
                if (index <= 0) null else line.take(index) to line.substring(index + 1).trim()
            }
            .toMap()

    private fun brand(): RomBrand {
        val value = "${Build.MANUFACTURER} ${Build.BRAND} ${Build.HARDWARE}".lowercase()
        return when {
            value.contains("xiaomi") || value.contains("redmi") || value.contains("poco") ||
                value.contains("miui") -> RomBrand.XIAOMI
            value.contains("honor") || value.contains("hihonor") -> RomBrand.HONOR
            value.contains("huawei") || value.contains("emui") -> RomBrand.HUAWEI
            value.contains("oppo") || value.contains("realme") || value.contains("oneplus") ||
                value.contains("coloros") -> RomBrand.OPPO
            value.contains("vivo") || value.contains("iqoo") -> RomBrand.VIVO
            value.contains("meizu") || value.contains("flyme") -> RomBrand.MEIZU
            value.contains("samsung") -> RomBrand.SAMSUNG
            else -> RomBrand.OTHER
        }
    }

    private data class Spec(
        val packageName: String,
        val className: String,
        val extraKey: String? = null,
    )

    private enum class RomBrand {
        XIAOMI,
        HUAWEI,
        HONOR,
        OPPO,
        VIVO,
        MEIZU,
        SAMSUNG,
        OTHER
    }
}

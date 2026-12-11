package me.rerere.rikkahub.pet

import android.content.Context
import android.provider.Settings

/** 宠物开关和选择很小，不值得为它加 DataStore 字段和迁移。 */
object PetPreferences {
    private const val FILE = "pet_overlay"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_PACK = "pack_id"
    private const val KEY_X = "x"
    private const val KEY_Y = "y"
    private const val KEY_SIZE_PERCENT = "size_percent"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun isEnabled(context: Context): Boolean = prefs(context).getBoolean(KEY_ENABLED, false)

    fun setEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_ENABLED, enabled).apply()
    }

    fun packId(context: Context): String? = prefs(context).getString(KEY_PACK, null)

    fun setPackId(context: Context, id: String) {
        prefs(context).edit().putString(KEY_PACK, id).apply()
    }

    fun sizePercent(context: Context): Int = prefs(context)
        .getInt(KEY_SIZE_PERCENT, 100)
        .coerceIn(40, 300)

    fun setSizePercent(context: Context, percent: Int) {
        prefs(context).edit().putInt(KEY_SIZE_PERCENT, percent.coerceIn(40, 300)).apply()
    }

    fun x(context: Context): Int = prefs(context).getInt(KEY_X, 24)

    fun y(context: Context): Int = prefs(context).getInt(KEY_Y, 240)

    fun setPosition(context: Context, x: Int, y: Int) {
        prefs(context).edit().putInt(KEY_X, x).putInt(KEY_Y, y).apply()
    }

    fun canDrawOverlays(context: Context): Boolean = Settings.canDrawOverlays(context)
}

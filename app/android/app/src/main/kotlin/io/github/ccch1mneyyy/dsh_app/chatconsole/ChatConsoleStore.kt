package io.github.ccch1mneyyy.dsh_app.chatconsole

import android.content.Context
import android.content.SharedPreferences

/** Where the beacon sat, whether the console is switched on, and the bound target. */
class ChatConsoleStore(context: Context) {
    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences("dsh_chat_console", Context.MODE_PRIVATE)

    var enabled: Boolean
        get() = prefs.getBoolean(KEY_ENABLED, false)
        set(v) = prefs.edit().putBoolean(KEY_ENABLED, v).apply()

    var x: Int
        get() = prefs.getInt(KEY_X, 12)
        set(v) = prefs.edit().putInt(KEY_X, v).apply()

    var y: Int
        get() = prefs.getInt(KEY_Y, 240)
        set(v) = prefs.edit().putInt(KEY_Y, v).apply()

    var bound: String?
        get() = prefs.getString(KEY_BOUND, null)
        set(v) = prefs.edit().putString(KEY_BOUND, v).apply()

    var panelW: Int
        get() = prefs.getInt(KEY_W, 0)
        set(v) = prefs.edit().putInt(KEY_W, v).apply()

    var panelH: Int
        get() = prefs.getInt(KEY_H, 0)
        set(v) = prefs.edit().putInt(KEY_H, v).apply()

    companion object {
        private const val KEY_ENABLED = "enabled"
        private const val KEY_X = "x"
        private const val KEY_Y = "y"
        private const val KEY_BOUND = "bound"
        private const val KEY_W = "panel_w"
        private const val KEY_H = "panel_h"
    }
}

package io.github.ccch1mneyyy.dsh_app.chatconsole

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings

/**
 * The MethodChannel `dsh/chat_console` endpoint without a Flutter import, so this module
 * compiles against android.jar alone. DshFlutterEngine wraps it:
 *
 * ```
 * MethodChannel(engine.dartExecutor.binaryMessenger, "dsh/chat_console").setMethodCallHandler { call, result ->
 *     ChatConsoleNative.emit = { method, args -> channel.invokeMethod(method, args) }
 *     ChatConsoleNative.dispatch(appContext, call.method, call.arguments) { result.success(it) }
 * }
 * ```
 *
 * Dart → here: `push {aiRunning, targets, bound, lines, streaming, problem}`, `setEnabled {enabled}`,
 * `status`, `requestPermission`, `expand`, `collapse`.
 * Here → Dart: `send {text, attachments?}`, `abort`, `pickTarget {key}`.
 */
object ChatConsoleNative {
    @Volatile
    var emit: ((String, Any?) -> Unit)? = null

    private fun overlay() = ChatConsoleService.overlay

    fun dispatch(context: Context, method: String, args: Any?, reply: (Any?) -> Unit) {
        val store = ChatConsoleStore(context)
        when (method) {
            "push" -> {
                val snap = ChatConsoleParser.snapshot(args)
                if (snap != null) {
                    if (store.enabled) {
                        ChatConsoleService.ensure(context, true)
                        overlay()?.sync(snap)
                    }
                }
                reply(null)
            }
            "setEnabled" -> {
                val on = (args as? Map<*, *>)?.get("enabled") == true
                store.enabled = on
                ChatConsoleService.ensure(context, on)
                if (!on) overlay()?.detach()
                reply(status(context))
            }
            "status" -> reply(status(context))
            "expand" -> {
                ChatConsoleService.ensure(context, true)
                overlay()?.attach()
                reply(null)
            }
            "collapse" -> {
                overlay()?.detach()
                reply(null)
            }
            "requestPermission" -> {
                val ok = try {
                    context.startActivity(
                        Intent(
                            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                            Uri.parse("package:${context.packageName}"),
                        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    )
                    true
                } catch (_: Exception) {
                    false
                }
                reply(ok)
            }
            else -> reply(null)
        }
    }

    private fun status(context: Context): Map<String, Any?> {
        val store = ChatConsoleStore(context)
        return mapOf(
            "enabled" to store.enabled,
            "running" to ChatConsoleService.running,
            "bound" to store.bound,
            "permission" to Settings.canDrawOverlays(context),
            "sdk" to android.os.Build.VERSION.SDK_INT,
        )
    }
}

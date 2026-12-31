package io.github.ccch1mneyyy.dsh_app.chatconsole

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.app.Service
import android.util.Log
import android.app.Activity

/**
 * Foreground service that keeps the process (and therefore Dart's engine connection) alive
 * while the chat console is out, and owns its windows. Type: specialUse — the manifest
 * declares the same `PROPERTY_SPECIAL_USE_FGS_SUBTYPE` string as PetOverlayService.
 */
class ChatConsoleService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val o = ChatConsoleOverlay(this)
        o.onSend = { text -> ChatConsoleNative.emit?.invoke("send", mapOf("text" to text)) }
        o.onAbort = { ChatConsoleNative.emit?.invoke("abort", null) }
        o.onPickTarget = { key -> ChatConsoleNative.emit?.invoke("pickTarget", mapOf("key" to key)) }
        ChatConsoleAttach.listener = { file ->
            ChatConsoleNative.emit?.invoke(
                "send",
                mapOf(
                    "text" to "",
                    "attachments" to listOf(
                        mapOf("name" to file.name, "mime" to file.mime, "bytes" to file.bytes),
                    ),
                ),
            )
        }
        overlay = o
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        ensureChannel()
        try {
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(NOTIFICATION_ID, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            } else {
                startForeground(NOTIFICATION_ID, notification())
            }
        } catch (e: Exception) {
            Log.w(TAG, "console service could not go foreground", e)
            stopSelf()
            return START_NOT_STICKY
        }
        overlay?.attach()
        running = true
        return START_STICKY
    }

    override fun onDestroy() {
        running = false
        overlay?.detach()
        overlay = null
        ChatConsoleAttach.listener = null
        super.onDestroy()
    }

    private fun ensureChannel() {
        val nm = getSystemService(NotificationManager::class.java) ?: return
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "DSH 聊天台", NotificationManager.IMPORTANCE_LOW).apply {
                    setShowBadge(false)
                },
            )
        }
    }

    private fun notification(): Notification {
        val open = PendingIntent.getActivity(
            this, NOTIFICATION_ID,
            Intent().setClassName(packageName, "io.github.ccch1mneyyy.dsh_app.MainActivity")
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val stop = PendingIntent.getService(
            this, NOTIFICATION_ID + 1,
            Intent(this, ChatConsoleService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_notify_chat)
            .setContentTitle("DSH 聊天台")
            .setContentText("悬浮聊天台运行中 · 点球展开")
            .setOngoing(true)
            .setContentIntent(open)
            .addAction(Notification.Action.Builder(null, "收起", stop).build())
            .build()
    }

    companion object {
        private const val TAG = "DshChatConsole"
        private const val CHANNEL_ID = "dsh-chat-console"
        private const val NOTIFICATION_ID = 3210
        const val ACTION_STOP = "io.github.ccch1mneyyy.dsh_app.CHAT_CONSOLE_STOP"

        @Volatile
        var overlay: ChatConsoleOverlay? = null
            private set

        @Volatile
        var running = false
            private set

        fun ensure(context: Context, on: Boolean) {
            if (on == running) return
            try {
                if (on) {
                    context.startForegroundService(Intent(context, ChatConsoleService::class.java))
                    running = true
                } else {
                    context.stopService(Intent(context, ChatConsoleService::class.java))
                    running = false
                }
            } catch (e: Exception) {
                Log.w(TAG, "console service refused", e)
                running = false
            }
        }
    }
}

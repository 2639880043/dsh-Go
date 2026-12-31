package io.github.ccch1mneyyy.dsh_app.chatconsole

/**
 * Floating chat console (悬浮聊天台) — native model.
 *
 * Dart pushes one [ConsoleSnapshot] per change over MethodChannel `dsh/chat_console`
 * (`app/lib/chatconsole/chat_console_channel.dart`); Kotlin draws it and sends back
 * what the person did (`send`, `abort`, `pickTarget`) on the same channel.
 */

/** One place a message can go: a chat session of a host, or a local engine process. */
data class ChatTarget(
    /** Opaque key Dart understands; `pid:<n>` for a local engine process. */
    val key: String,
    val title: String,
    val subtitle: String,
    val running: Boolean,
    /** Encoded HostRef, exactly as Dart's `HostRef.encode()` writes it. */
    val host: String? = null,
    val sessionId: String? = null,
    val pid: Int = 0,
)

/** One message of the bound conversation. */
data class ChatLine(
    val fromUser: Boolean,
    val text: String,
    val note: String? = null,
    val pending: Boolean = false,
)

data class ConsoleSnapshot(
    val aiRunning: Boolean = false,
    val targets: List<ChatTarget> = emptyList(),
    val bound: String? = null,
    val lines: List<ChatLine> = emptyList(),
    val streaming: Boolean = false,
    val problem: String? = null,
)

/** Reads what Dart's `Map` argument carries; never throws on a malformed push. */
object ChatConsoleParser {
    private const val MAX_TEXT = 8000
    private const val MAX_LINES = 60
    private const val MAX_TARGETS = 40

    private fun clean(value: Any?, max: Int): String? {
        val s = value as? String ?: return null
        val t = s.trim()
        if (t.isEmpty()) return null
        return if (t.length > max) t.substring(0, max) else t
    }

    private fun target(raw: Any?): ChatTarget? {
        val m = raw as? Map<*, *> ?: return null
        val key = clean(m["key"], 300) ?: return null
        val title = clean(m["title"], 60) ?: key
        return ChatTarget(
            key = key,
            title = title,
            subtitle = clean(m["subtitle"], 60) ?: "",
            running = m["running"] == true,
            host = clean(m["host"], 2000),
            sessionId = clean(m["sessionId"], 300),
            pid = (m["pid"] as? Number)?.toInt() ?: 0,
        )
    }

    private fun line(raw: Any?): ChatLine? {
        val m = raw as? Map<*, *> ?: return null
        val text = clean(m["text"], MAX_TEXT) ?: return null
        val role = m["role"] as? String
        return ChatLine(
            fromUser = role == "user",
            text = text,
            note = clean(m["note"], 60),
            pending = m["pending"] == true,
        )
    }

    fun snapshot(args: Any?): ConsoleSnapshot? {
        val m = args as? Map<*, *> ?: return null
        val targets = (m["targets"] as? List<*>).orEmpty().mapNotNull(::target).take(MAX_TARGETS)
        val lines = (m["lines"] as? List<*>).orEmpty().mapNotNull(::line).takeLast(MAX_LINES)
        return ConsoleSnapshot(
            aiRunning = m["aiRunning"] == true,
            targets = targets,
            bound = clean(m["bound"], 300),
            lines = lines,
            streaming = m["streaming"] == true,
            problem = clean(m["problem"], 120),
        )
    }
}

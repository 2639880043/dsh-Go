package io.github.ccch1mneyyy.dsh_app.chatconsole

import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.io.File

/** Local processes an agent or engine may be running in: pid out of /proc, no shell noise. */
data class LocalProcess(val pid: Int, val label: String, val cmd: String)

object LocalProcesses {
    private val KEEP = listOf(
        "node", "dsh", "deepseek", "claude", "codex", "pi", "gemini", "opencode",
        "proot", "tini", "bun", "python", "uvicorn", "termux",
    )

    /** Up to [limit] candidates, agent-looking ones first; never this process. */
    fun list(limit: Int = 12): List<LocalProcess> {
        val self = android.os.Process.myPid()
        val out = ArrayList<LocalProcess>()
        val dir = File("/proc")
        val dirs = dir.listFiles() ?: return emptyList()
        for (f in dirs) {
            val pid = f.name.toIntOrNull() ?: continue
            if (pid == self) continue
            val raw = try {
                File(f, "cmdline").readBytes()
            } catch (_: Exception) {
                continue
            }
            if (raw.isEmpty()) continue
            val cmd = String(raw).replace('\u0000', ' ').trim()
            if (cmd.isEmpty()) continue
            val exe = cmd.substringBefore(' ')
            if (KEEP.any { cmd.contains(it, ignoreCase = true) }) {
                out.add(LocalProcess(pid, "${exe.substringAfterLast('/').take(18)} · $pid", cmd.take(80)))
            }
            if (out.size >= limit) break
        }
        return out
    }
}

/**
 * The target list: every chat session Dart reported, then the agent-looking local
 * processes. Tapping a row calls [onPick] with its key (`pid:<n>` for processes).
 */
class TargetPickerView(context: Context, private val onPick: (String) -> Unit, private val onClose: () -> Unit) :
    LinearLayout(context) {

    private val list = LinearLayout(context)
    private val scroll = ScrollView(context)

    init {
        orientation = VERTICAL
        setPadding(context.dp(12f), context.dp(10f), context.dp(12f), context.dp(12f))
        background = GlassDrawable(
            ConsoleColors.surfaceTop(context),
            ConsoleColors.surfaceBottom(context),
            ConsoleColors.hairline(context),
            context.dp(20f).toFloat(),
            context.dp(1f).toFloat(),
        )
        val head = TextView(context).apply {
            text = "选择目标"
            setTextColor(ConsoleColors.ink(context))
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, 0, 0, context.dp(6f))
        }
        addView(head)
        list.orientation = VERTICAL
        scroll.addView(list, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        scroll.isVerticalScrollBarEnabled = false
        addView(scroll, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        val close = TextView(context).apply {
            text = "关闭"
            setTextColor(ConsoleColors.muted(context))
            textSize = 12f
            gravity = Gravity.CENTER
            setPadding(0, context.dp(8f), 0, 0)
            setOnClickListener { onClose() }
        }
        addView(close, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
    }

    fun render(targets: List<ChatTarget>, bound: String?) {
        list.removeAllViews()
        val sessions = targets.filter { it.pid == 0 }
        list.addView(section("会话"))
        if (sessions.isEmpty()) list.addView(hint("还没有会话。"))
        sessions.forEach { list.addView(row(it, it.key == bound)) }

        list.addView(section("本机进程"))
        val locals = LocalProcesses.list()
        if (locals.isEmpty()) list.addView(hint("没有找到引擎进程。"))
        locals.forEach { p ->
            val key = "pid:${p.pid}"
            val t = ChatTarget(key, p.label, p.cmd, running = true, pid = p.pid)
            list.addView(row(t, key == bound))
        }
    }

    private fun section(title: String): TextView =
        TextView(context).apply {
            text = title
            setTextColor(ConsoleColors.NEON_B)
            textSize = 11.5f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, context.dp(8f), 0, context.dp(4f))
        }

    private fun hint(text: String): TextView =
        TextView(context).apply {
            this.text = text
            setTextColor(ConsoleColors.muted(context))
            textSize = 12f
            setPadding(context.dp(2f), context.dp(4f), 0, context.dp(4f))
        }

    private fun row(t: ChatTarget, selected: Boolean): LinearLayout {
        val r = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(context.dp(10f), context.dp(9f), context.dp(10f), context.dp(9f))
            background = GradientDrawable().apply {
                cornerRadius = context.dp(12f).toFloat()
                setColor(if (selected) withAlpha(ConsoleColors.NEON_A, 70) else 0x14FFFFFF)
                setStroke(context.dp(1f), if (selected) withAlpha(ConsoleColors.NEON_B, 160) else ConsoleColors.hairline(context))
            }
        }
        val dot = TextView(context).apply {
            text = if (t.running) "●" else "○"
            setTextColor(if (t.running) ConsoleColors.OK else ConsoleColors.muted(context))
            textSize = 11f
        }
        r.addView(dot, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
            marginEnd = context.dp(8f)
        })
        val col = LinearLayout(context).apply { orientation = VERTICAL }
        col.addView(TextView(context).apply {
            text = t.title
            setTextColor(ConsoleColors.ink(context))
            textSize = 13f
        })
        if (t.subtitle.isNotEmpty()) {
            col.addView(TextView(context).apply {
                text = t.subtitle
                setTextColor(ConsoleColors.muted(context))
                textSize = 11f
            })
        }
        r.addView(col, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        r.setOnClickListener { onPick(t.key) }
        return r
    }
}
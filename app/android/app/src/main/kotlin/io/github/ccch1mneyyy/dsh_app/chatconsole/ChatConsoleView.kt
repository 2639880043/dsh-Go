package io.github.ccch1mneyyy.dsh_app.chatconsole

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.animation.LinearInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * The floating beacon: a 56dp disc with a neon ring and a breathing halo. It is
 * brighter while an agent is running and dim while everything is idle.
 */
class BeaconView(context: Context) : FrameLayout(context) {
    private val glow = GlowDrawable()
    private val ring = NeonRingDrawable(context.dp(2.5f).toFloat())
    private val disc = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        colors = intArrayOf(0xFF1A2030.toInt(), 0xFF0D1119.toInt())
    }
    private val label = TextView(context).apply {
        text = "AI"
        setTextColor(ConsoleColors.DARK_INK)
        textSize = 13f
        typeface = Typeface.DEFAULT_BOLD
        gravity = Gravity.CENTER
    }
    private var running = false
    private val ringAnim = ValueAnimator.ofFloat(0f, 360f).apply {
        duration = 5200
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener { ring.setAngle(it.animatedValue as Float) }
    }
    private val glowAnim = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 1600
        repeatCount = ValueAnimator.INFINITE
        repeatMode = ValueAnimator.REVERSE
        addUpdateListener { glow.setLevel(((it.animatedValue as Float) * (if (running) 1f else 0.35f))) }
    }

    init {
        setWillNotDraw(false)
        addView(label, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        background = disc
        alpha = 0f
    }

    fun setRunning(on: Boolean) {
        running = on
        glowAnim.duration = if (on) 1400 else 3600
        label.text = if (on) "AI ●" else "AI"
        label.setTextColor(if (on) ConsoleColors.DARK_INK else ConsoleColors.DARK_MUTED)
        ringAnim.duration = if (on) 4200 else 9000
    }

    override fun onDraw(canvas: Canvas) {
        glow.bounds = Rect(0, 0, width, height)
        glow.draw(canvas)
        super.onDraw(canvas)
        ring.bounds = Rect(0, 0, width, height)
        ring.draw(canvas)
    }

    fun start() {
        if (!ringAnim.isStarted) ringAnim.start()
        if (!glowAnim.isStarted) glowAnim.start()
    }

    fun stop() {
        ringAnim.cancel()
        glowAnim.cancel()
    }

    fun appear() {
        animate().alpha(1f).scaleX(1f).scaleY(1f)
            .setInterpolator(OvershootInterpolator(1.6f)).setDuration(320).start()
    }

    fun vanish() {
        animate().alpha(0f).scaleX(0.6f).scaleY(0.6f).setDuration(200).start()
    }
}

/**
 * The chat panel: target chip, message bubbles, a thinking row, the input field and
 * the three attachment keys. It never talks to Dart itself — every gesture is a
 * callback the [ChatConsoleOverlay] turns into a channel call.
 */
class PanelView(context: Context) : LinearLayout(context) {
    var onSend: ((String) -> Unit)? = null
    var onAttach: ((String) -> Unit)? = null
    var onPickTarget: (() -> Unit)? = null
    var onClose: (() -> Unit)? = null
    var onAbort: (() -> Unit)? = null

    private val targetChip = TextView(context)
    private val title = TextView(context)
    private val close = TextView(context)
    private val thinking = TextView(context)
    private val scroller = ScrollView(context)
    private val messages = LinearLayout(context)
    private val input = EditText(context)
    private val sendKey = TextView(context)
    private val abortKey = TextView(context)
    private val photoKey = TextView(context)
    private val videoKey = TextView(context)
    private val fileKey = TextView(context)

    private var streaming = false

    init {
        orientation = VERTICAL
        setPadding(context.dp(12f), context.dp(10f), context.dp(12f), context.dp(12f))
        background = GlassDrawable(
            ConsoleColors.surfaceTop(context),
            ConsoleColors.surfaceBottom(context),
            ConsoleColors.hairline(context),
            context.dp(22f).toFloat(),
            context.dp(1f).toFloat(),
        )
        buildHeader()
        buildMessages()
        buildInput()
        buildAttachRow()
    }

    private fun pill(bg: Int, ink: Int, text: String, size: Float = 12f): TextView =
        TextView(context).apply {
            this.text = text
            setTextColor(ink)
            textSize = size
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(context.dp(10f), context.dp(6f), context.dp(10f), context.dp(6f))
            this.background = GradientDrawable().apply {
                cornerRadius = context.dp(14f).toFloat()
                setColor(bg)
                setStroke(context.dp(1f), ConsoleColors.hairline(context))
            }
        }

    private fun buildHeader() {
        val row = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        title.text = "DSH 聊天台"
        title.setTextColor(ConsoleColors.ink(context))
        title.textSize = 14f
        title.typeface = Typeface.DEFAULT_BOLD
        row.addView(title, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))

        targetChip.text = "目标"
        targetChip.setTextColor(ConsoleColors.ink(context))
        targetChip.textSize = 12f
        targetChip.gravity = Gravity.CENTER
        targetChip.setPadding(context.dp(10f), context.dp(5f), context.dp(10f), context.dp(5f))
        targetChip.background = GradientDrawable().apply {
            cornerRadius = context.dp(14f).toFloat()
            colors = intArrayOf(withAlpha(ConsoleColors.NEON_A, 60), withAlpha(ConsoleColors.NEON_B, 60))
            gradientType = GradientDrawable.LINEAR_GRADIENT
            orientation = GradientDrawable.Orientation.LEFT_RIGHT
            setStroke(context.dp(1f), withAlpha(ConsoleColors.NEON_B, 140))
        }
        targetChip.setOnClickListener { onPickTarget?.invoke() }
        row.addView(targetChip, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
            marginEnd = context.dp(8f)
        })

        close.text = "✕"
        close.setTextColor(ConsoleColors.muted(context))
        close.textSize = 15f
        close.setPadding(context.dp(8f), context.dp(4f), context.dp(8f), context.dp(4f))
        close.setOnClickListener { onClose?.invoke() }
        row.addView(close, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        addView(row, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = context.dp(8f)
        })
    }

    private fun buildMessages() {
        messages.orientation = VERTICAL
        messages.setPadding(0, context.dp(2f), 0, context.dp(2f))
        scroller.addView(messages, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        scroller.isFillViewport = true
        scroller.isVerticalScrollBarEnabled = false
        addView(scroller, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))

        thinking.text = "● ● ●"
        thinking.setTextColor(ConsoleColors.NEON_B)
        thinking.textSize = 12f
        thinking.setPadding(context.dp(6f), context.dp(4f), 0, 0)
        thinking.visibility = GONE
        addView(thinking, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        val pulse = ValueAnimator.ofFloat(0.35f, 1f).apply {
            duration = 900
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
            addUpdateListener { thinking.alpha = it.animatedValue as Float }
        }
        pulse.start()
    }

    private fun buildInput() {
        val row = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, context.dp(6f), 0, 0)
        }
        input.hint = "说点什么…"
        input.setHintTextColor(ConsoleColors.muted(context))
        input.setTextColor(ConsoleColors.ink(context))
        input.textSize = 13f
        input.maxLines = 4
        input.minLines = 1
        input.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or
            InputType.TYPE_TEXT_FLAG_MULTI_LINE
        input.background = GradientDrawable().apply {
            cornerRadius = context.dp(12f).toFloat()
            setColor(ConsoleColors.field(context))
            setStroke(context.dp(1f), ConsoleColors.hairline(context))
        }
        input.setPadding(context.dp(10f), context.dp(8f), context.dp(10f), context.dp(8f))
        row.addView(input, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))

        sendKey.text = "发送"
        sendKey.setTextColor(0xFF0A0E16.toInt())
        sendKey.textSize = 12f
        sendKey.typeface = Typeface.DEFAULT_BOLD
        sendKey.gravity = Gravity.CENTER
        sendKey.setPadding(context.dp(12f), context.dp(9f), context.dp(12f), context.dp(9f))
        sendKey.background = GradientDrawable().apply {
            cornerRadius = context.dp(12f).toFloat()
            gradientType = GradientDrawable.LINEAR_GRADIENT
            orientation = GradientDrawable.Orientation.LEFT_RIGHT
            colors = intArrayOf(ConsoleColors.NEON_B, ConsoleColors.NEON_A)
        }
        sendKey.setOnClickListener { submit() }
        row.addView(sendKey, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
            marginStart = context.dp(8f)
        })

        abortKey.text = "停"
        abortKey.setTextColor(ConsoleColors.DANGER)
        abortKey.textSize = 12f
        abortKey.gravity = Gravity.CENTER
        abortKey.setPadding(context.dp(10f), context.dp(9f), context.dp(10f), context.dp(9f))
        abortKey.background = GradientDrawable().apply {
            cornerRadius = context.dp(12f).toFloat()
            setColor(ConsoleColors.field(context))
        }
        abortKey.setOnClickListener { onAbort?.invoke() }
        abortKey.visibility = GONE
        row.addView(abortKey, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
            marginStart = context.dp(6f)
        })
        addView(row, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
    }

    private fun buildAttachRow() {
        val row = LinearLayout(context).apply {
            orientation = HORIZONTAL
            setPadding(0, context.dp(8f), 0, 0)
        }
        fun key(label: String, mode: String): TextView =
            pill(ConsoleColors.field(context), ConsoleColors.ink(context), label, 12f).apply {
                setOnClickListener { onAttach?.invoke(mode) }
            }
        photoKey.text = "照片"; photoKey.textSize = 12f
        val photo = key("🖼 照片", ChatConsoleAttach.MODE_PHOTO)
        val video = key("🎬 视频", ChatConsoleAttach.MODE_VIDEO)
        val file = key("📎 文件", ChatConsoleAttach.MODE_FILE)
        row.addView(photo, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = context.dp(6f) })
        row.addView(video, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = context.dp(6f) })
        row.addView(file, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        addView(row, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
    }

    private fun submit() {
        val text = input.text?.toString()?.trim().orEmpty()
        if (text.isEmpty()) return
        input.setText("")
        onSend?.invoke(text)
    }

    /** Draws one snapshot: chip label, bubbles, thinking row, abort key. */
    fun render(snapshot: ConsoleSnapshot) {
        streaming = snapshot.streaming
        abortKey.visibility = if (snapshot.streaming) VISIBLE else GONE
        thinking.visibility = if (snapshot.streaming) VISIBLE else GONE
        val bound = snapshot.targets.firstOrNull { it.key == snapshot.bound }
        targetChip.text = when {
            bound != null && bound.running -> "● ${bound.title}"
            bound != null -> "○ ${bound.title}"
            snapshot.targets.isEmpty() -> "目标 · 无"
            else -> "选目标 ${snapshot.targets.size}"
        }
        messages.removeAllViews()
        if (snapshot.lines.isEmpty()) {
            val empty = TextView(context).apply {
                text = if (snapshot.aiRunning) "AI 正在跑，说句话接着来。" else "还没有消息。"
                setTextColor(ConsoleColors.muted(context))
                textSize = 12f
                setPadding(context.dp(2f), context.dp(10f), 0, 0)
            }
            messages.addView(empty)
        } else {
            snapshot.lines.forEachIndexed { index, line ->
                messages.addView(bubble(line, last = index == snapshot.lines.lastIndex && snapshot.streaming))
            }
        }
        snapshot.problem?.let { problem ->
            val tv = TextView(context).apply {
                text = "⚠ $problem"
                setTextColor(ConsoleColors.DANGER)
                textSize = 11f
                setPadding(context.dp(2f), context.dp(6f), 0, 0)
            }
            messages.addView(tv)
        }
        scroller.post { scroller.fullScroll(View.FOCUS_DOWN) }
    }

    private fun bubble(line: ChatLine, last: Boolean): View {
        val row = LinearLayout(context).apply {
            orientation = HORIZONTAL
            setPadding(0, context.dp(3f), 0, context.dp(3f))
            gravity = if (line.fromUser) Gravity.END else Gravity.START
        }
        val text = StringBuilder(line.text)
        if (last) text.append(" ▍")
        if (!line.note.isNullOrEmpty()) text.append("\n· ").append(line.note)
        val tv = TextView(context).apply {
            this.text = text.toString()
            setTextColor(ConsoleColors.ink(context))
            textSize = 12.5f
            maxWidth = (context.resources.displayMetrics.widthPixels * 0.62f).toInt()
            setPadding(context.dp(10f), context.dp(7f), context.dp(10f), context.dp(7f))
            background = GradientDrawable().apply {
                cornerRadius = context.dp(13f).toFloat()
                setColor(if (line.fromUser) ConsoleColors.USER_BUBBLE else ConsoleColors.AI_BUBBLE)
                setStroke(context.dp(1f), ConsoleColors.hairline(context))
            }
        }
        row.addView(tv)
        return row
    }
}

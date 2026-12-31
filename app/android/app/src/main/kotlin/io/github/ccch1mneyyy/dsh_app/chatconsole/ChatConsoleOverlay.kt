package io.github.ccch1mneyyy.dsh_app.chatconsole

import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.os.Build
import android.os.SystemClock
import android.util.Log
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.animation.OvershootInterpolator

/**
 * Owns the three overlay windows: the beacon, the chat panel and the target picker.
 * Everything is main-thread; call from the service or the channel handler only.
 */
class ChatConsoleOverlay(private val context: Context) {
    private val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val store = ChatConsoleStore(context)

    private var beacon: BeaconView? = null
    private var beaconLp: WindowManager.LayoutParams? = null
    private var panel: PanelView? = null
    private var panelLp: WindowManager.LayoutParams? = null
    private var picker: TargetPickerView? = null
    private var pickerLp: WindowManager.LayoutParams? = null

    private var snapshot = ConsoleSnapshot()
    private var expanded = false
    private var attached = false

    var onSend: ((String) -> Unit)? = null
    var onAbort: (() -> Unit)? = null
    var onPickTarget: ((String) -> Unit)? = null
    var onAttach: ((String) -> Unit)? = null

    private val metric get() = context.resources.displayMetrics

    /** Adds the beacon if the console is on and something is worth showing. */
    fun sync(snap: ConsoleSnapshot) {
        snapshot = snap
        if (!attached) return
        // The ball stays out whenever the console is on; it only gets brighter when the
        // agent is running. Gating it on a non-empty snapshot made it invisible before
        // the first session had loaded, which is exactly when the user looks for it.
        ensureBeacon()
        beacon?.setRunning(snap.aiRunning || snap.streaming)
        panel?.render(snap)
    }

    fun attach() {
        if (attached) return
        attached = true
        ensureBeacon()
        sync(snapshot)
    }

    fun detach() {
        attached = false
        collapse()
        removePicker()
        removeBeacon()
    }

    /* ---------------- beacon ---------------- */

    private fun beaconLp(): WindowManager.LayoutParams =
        WindowManager.LayoutParams(
            context.dp(56f), context.dp(56f),
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = store.x.coerceAtLeast(0)
            y = store.y.coerceAtLeast(0)
            if (Build.VERSION.SDK_INT >= 28) layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }

    private fun ensureBeacon() {
        if (beacon != null) return
        val b = BeaconView(context)
        val lp = beaconLp()
        b.setOnTouchListener(DragListener(lp, b) { expanded -> if (expanded) collapse() else expand() })
        try {
            wm.addView(b, lp)
            beacon = b
            beaconLp = lp
            b.start()
            b.appear()
            Log.i(TAG, "beacon attached at ${lp.x},${lp.y}")
        } catch (e: Exception) {
            Log.w(TAG, "beacon refused by the window manager", e)
        }
    }

    private fun removeBeacon() {
        val b = beacon ?: return
        b.stop()
        try { wm.removeViewImmediate(b) } catch (_: Exception) {}
        beacon = null
        beaconLp = null
    }

    /** Drag, edge snap on release, tap to toggle the panel. */
    private inner class DragListener(
        private val lp: WindowManager.LayoutParams,
        private val view: View,
        private val onTap: (Boolean) -> Unit,
    ) : View.OnTouchListener {
        private var downX = 0f
        private var downY = 0f
        private var startX = 0
        private var startY = 0
        private var moved = false
        private var downAt = 0L

        override fun onTouch(v: View, e: MotionEvent): Boolean {
            return when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.rawX; downY = e.rawY
                    startX = lp.x; startY = lp.y
                    moved = false
                    downAt = SystemClock.uptimeMillis()
                    view.animate().scaleX(1.08f).scaleY(1.08f).setDuration(90).start()
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - downX
                    val dy = e.rawY - downY
                    if (kotlin.math.abs(dx) > context.dp(4f) || kotlin.math.abs(dy) > context.dp(4f)) moved = true
                    lp.x = startX + dx.toInt()
                    lp.y = startY + dy.toInt()
                    try { wm.updateViewLayout(view, lp) } catch (_: Exception) {}
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    view.animate().scaleX(1f).scaleY(1f).setDuration(120).start()
                    if (moved) {
                        snapX(lp, view)
                        store.x = lp.x
                        store.y = lp.y
                        movePanelBeside(lp)
                    } else if (SystemClock.uptimeMillis() - downAt > 600L) {
                        openSettings()
                    } else {
                        onTap(expanded)
                    }
                    true
                }
                else -> false
            }
        }
    }

    /** Long press on the beacon: the endpoint / key / model dialog + Alpine install. */
    private fun openSettings() {
        try {
            val intent = Intent(context, ChatConsoleConfigActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        } catch (e: Exception) {
            Log.w(TAG, "settings refused", e)
        }
    }

    private fun snapX(lp: WindowManager.LayoutParams, view: View) {
        val w = context.dp(56f)
        val mid = metric.widthPixels / 2
        val target = if (lp.x + w / 2 < mid) context.dp(8f) else metric.widthPixels - w - context.dp(8f)
        lp.x = target
        lp.y = lp.y.coerceIn(context.dp(24f), metric.heightPixels - w - context.dp(24f))
        try { wm.updateViewLayout(view, lp) } catch (_: Exception) {}
    }

    /* ---------------- panel ---------------- */

    private fun panelLp(): WindowManager.LayoutParams {
        val w = if (store.panelW > 0) store.panelW else minOf(context.dp(344f), metric.widthPixels - context.dp(24f))
        val h = if (store.panelH > 0) store.panelH else minOf(context.dp(520f), (metric.heightPixels * 0.66f).toInt())
        return WindowManager.LayoutParams(
            w, h,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
            x = (metric.widthPixels - w) / 2
            y = (metric.heightPixels * 0.18f).toInt()
            if (Build.VERSION.SDK_INT >= 28) layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
    }

    private fun expand() {
        if (panel != null) return
        val p = PanelView(context)
        val lp = panelLp()
        p.onSend = { text -> onSend?.invoke(text) }
        p.onAbort = { onAbort?.invoke() }
        p.onClose = { collapse() }
        p.onPickTarget = { togglePicker(lp) }
        p.onAttach = { mode -> ChatConsoleAttach.launch(context, mode) }
        p.render(snapshot)
        p.alpha = 0f
        p.scaleX = 0.92f
        p.scaleY = 0.92f
        p.pivotX = 0f
        p.pivotY = 0f
        try {
            wm.addView(p, lp)
            panel = p
            panelLp = lp
            expanded = true
            p.animate().alpha(1f).scaleX(1f).scaleY(1f)
                .setInterpolator(OvershootInterpolator(1.4f)).setDuration(260).start()
        } catch (e: Exception) {
            Log.w(TAG, "panel refused by the window manager", e)
            removeBeacon()
        }
    }

    private fun collapse() {
        val p = panel ?: return
        removePicker()
        expanded = false
        p.animate().alpha(0f).scaleX(0.9f).scaleY(0.9f).setDuration(160).withEndAction {
            try { wm.removeViewImmediate(p) } catch (_: Exception) {}
        }.start()
        panel = null
        panelLp = null
    }

    private fun movePanelBeside(beaconLp: WindowManager.LayoutParams) {
        val lp = panelLp ?: return
        lp.x = (metric.widthPixels - lp.width) / 2
        panel?.let { try { wm.updateViewLayout(it, lp) } catch (_: Exception) {} }
    }

    /* ---------------- picker ---------------- */

    private fun togglePicker(anchor: WindowManager.LayoutParams) {
        if (picker != null) {
            removePicker()
            return
        }
        val view = TargetPickerView(context, onPick = { key ->
            onPickTarget?.invoke(key)
            store.bound = key
            removePicker()
        }, onClose = { removePicker() })
        view.render(snapshot.targets, snapshot.bound)
        val w = minOf(context.dp(320f), metric.widthPixels - context.dp(32f))
        val h = minOf(context.dp(420f), (metric.heightPixels * 0.6f).toInt())
        val lp = WindowManager.LayoutParams(
            w, h,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = (metric.widthPixels - w) / 2
            y = (metric.heightPixels * 0.24f).toInt()
        }
        view.alpha = 0f
        view.scaleY = 0.9f
        try {
            wm.addView(view, lp)
            picker = view
            pickerLp = lp
            view.animate().alpha(1f).scaleY(1f).setDuration(180).start()
        } catch (_: Exception) {
            removePicker()
        }
    }

    private fun removePicker() {
        val v = picker ?: return
        try { wm.removeViewImmediate(v) } catch (_: Exception) {}
        picker = null
        pickerLp = null
    }

    companion object {
        private const val TAG = "DshChatConsole"
    }
}

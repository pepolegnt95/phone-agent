package com.phoneuse.voice

import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.net.Uri
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import com.phoneuse.team.RunTrace
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.hypot

/**
 * Messenger-style floating bubble for Jarvis: a small draggable orb that stays on top of other apps.
 * Needs the user-granted "draw over other apps" permission (SYSTEM_ALERT_WINDOW); without it [show]
 * does nothing and the settings toggle sends the user to the system grant screen.
 *
 * Tap = talk (or open the app when no live controller is registered), long-press = dismiss,
 * drag to the bottom-center X zone = dismiss. The ring color shows the phase: gold idle,
 * arc-reactor cyan listening/speaking, red working, grey error. Iron Man palette to match the theme.
 */
object JarvisBubble {

    private var view: BubbleView? = null
    private var params: WindowManager.LayoutParams? = null
    private var controller: JarvisController? = null
    private var watchJob: Job? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    fun canDraw(context: Context): Boolean = Settings.canDrawOverlays(context)

    /** The system grant screen for "draw over other apps", for the settings toggle. */
    fun grantIntent(context: Context): Intent =
        Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun show(context: Context, jarvis: JarvisController?) {
        controller = jarvis ?: controller
        if (view != null || !canDraw(context)) return
        val app = context.applicationContext
        val wm = app.getSystemService(WindowManager::class.java) ?: return
        val size = (64 * app.resources.displayMetrics.density).toInt()
        val p = WindowManager.LayoutParams(
            size, size,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 24
            y = app.resources.displayMetrics.heightPixels / 3
            title = "Jarvis"
        }
        val bubble = BubbleView(app, onTap = { tap(app) }, onDismiss = { hide() })
        runCatching { wm.addView(bubble, p) }.onFailure {
            RunTrace.log("jarvis", "bubble", "show-failed", it.message ?: "")
            return
        }
        view = bubble
        params = p
        watchState()
        RunTrace.log("jarvis", "bubble", "shown")
    }

    fun hide() {
        val bubble = view ?: return
        val wm = bubble.context.getSystemService(WindowManager::class.java)
        runCatching { wm?.removeView(bubble) }
        view = null
        params = null
        watchJob?.cancel()
        watchJob = null
        RunTrace.log("jarvis", "bubble", "hidden")
    }

    val showing: Boolean get() = view != null

    private fun tap(context: Context) {
        val jarvis = controller
        if (jarvis != null) {
            jarvis.tapOrb()
        } else {
            // No live controller (app process restarted): open the assistant instead.
            val launch = context.packageManager.getLaunchIntentForPackage(context.packageName)
            launch?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            runCatching { context.startActivity(launch) }
        }
    }

    private fun watchState() {
        watchJob?.cancel()
        val jarvis = controller ?: return
        watchJob = scope.launch {
            jarvis.state.collect { state -> view?.phase = state.phase }
        }
    }

    internal fun moveBy(dx: Int, dy: Int): Boolean {
        val bubble = view ?: return false
        val p = params ?: return false
        p.x += dx
        p.y += dy
        val wm = bubble.context.getSystemService(WindowManager::class.java) ?: return false
        return runCatching { wm.updateViewLayout(bubble, p) }.isSuccess
    }

    internal fun position(): Pair<Int, Int> = (params?.x ?: 0) to (params?.y ?: 0)
}

private class BubbleView(
    context: Context,
    private val onTap: () -> Unit,
    private val onDismiss: () -> Unit,
) : View(context) {

    var phase: JarvisPhase = JarvisPhase.IDLE
        set(value) {
            field = value
            invalidate()
        }

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(0x8E, 0x16, 0x1C) }
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 5f * resources.displayMetrics.density
    }
    private val core = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(0xBF, 0xF3, 0xFA) }
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(0xFF, 0xF3, 0xE6)
        textAlign = Paint.Align.CENTER
        textSize = 13f * resources.displayMetrics.density
        isFakeBoldText = true
    }

    override fun onDraw(canvas: Canvas) {
        val cx = width / 2f
        val cy = height / 2f
        val r = minOf(width, height) / 2f - ring.strokeWidth
        ring.color = when (phase) {
            JarvisPhase.IDLE -> Color.rgb(0xE8, 0xB8, 0x4B)       // gold
            JarvisPhase.LISTENING, JarvisPhase.SPEAKING -> Color.rgb(0x7F, 0xE7, 0xF2) // arc reactor
            JarvisPhase.THINKING, JarvisPhase.WORKING -> Color.rgb(0xFF, 0x5A, 0x4E)   // armor red
            JarvisPhase.ERROR -> Color.rgb(0x8A, 0x8A, 0x8A)
        }
        canvas.drawCircle(cx, cy, r, fill)
        canvas.drawCircle(cx, cy, r, ring)
        canvas.drawCircle(cx, cy - r * 0.28f, r * 0.22f, core)
        canvas.drawText("جارفيس", cx, cy + r * 0.55f, label)
    }

    private var downX = 0f
    private var downY = 0f
    private var downAt = 0L
    private var dragged = false

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.rawX; downY = event.rawY
                downAt = System.currentTimeMillis()
                dragged = false
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = (event.rawX - downX).toInt()
                val dy = (event.rawY - downY).toInt()
                if (hypot(dx.toDouble(), dy.toDouble()) > 12) dragged = true
                if (dragged && JarvisBubble.moveBy(dx, dy)) {
                    downX = event.rawX; downY = event.rawY
                }
            }
            MotionEvent.ACTION_UP -> {
                val heldMs = System.currentTimeMillis() - downAt
                val metrics = resources.displayMetrics
                val (x, y) = JarvisBubble.position()
                val inDismissZone = y > metrics.heightPixels * 0.82f &&
                    abs(x + width / 2 - metrics.widthPixels / 2) < metrics.widthPixels * 0.18f
                when {
                    inDismissZone -> onDismiss()
                    !dragged && heldMs >= 600 -> onDismiss() // long-press
                    !dragged -> onTap()
                }
            }
        }
        return true
    }
}

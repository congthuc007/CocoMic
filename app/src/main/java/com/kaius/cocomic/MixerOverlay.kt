package com.kaius.cocomic

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import kotlin.math.abs
import kotlin.math.roundToInt

internal fun overlayOffset(fraction: Float, available: Int) =
    (fraction.coerceIn(0f, 1f) * available.coerceAtLeast(0)).roundToInt()

internal fun overlayFraction(offset: Int, available: Int): Float =
    if (available > 0) (offset.toFloat() / available).coerceIn(0f, 1f) else 0f

internal class MixerOverlay(
    private val context: Context,
    private val mute: (Boolean) -> Unit,
    private val gain: (Int) -> Unit,
    private val stop: () -> Unit,
    private val open: () -> Unit,
    private val hide: () -> Unit,
) {
    private val window = context.getSystemService(WindowManager::class.java)
    private val preferences = context.getSharedPreferences("mixer_overlay", Context.MODE_PRIVATE)
    private val density = context.resources.displayMetrics.density
    private var xFraction = preferences.getFloat("x", 1f)
    private var yFraction = preferences.getFloat("y", 0.4f)
    private var expanded = false
    private var attached = false
    private var dragging = false
    private var muted = false
    private val params = WindowManager.LayoutParams(
        WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
        PixelFormat.TRANSLUCENT,
    ).apply { gravity = Gravity.TOP or Gravity.LEFT }

    private val bubble = TextView(context).apply {
        text = "MIC"
        gravity = Gravity.CENTER
        textSize = 15f
        setTextColor(Color.rgb(25, 32, 0))
        background = fill(Color.rgb(188, 255, 0), 28)
        minWidth = dp(56)
        minHeight = dp(56)
        contentDescription = "Mở điều khiển mic CocoMic"
        makeDragHandle(this) { toggle() }
    }
    private val status = label()
    private val level = SeekBar(context).apply {
        max = 100
        contentDescription = "Mức giọng hát"
        setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(view: SeekBar, progress: Int, fromUser: Boolean) { if (fromUser) gain(progress) }
            override fun onStartTrackingTouch(view: SeekBar) = Unit
            override fun onStopTrackingTouch(view: SeekBar) = Unit
        })
    }
    private val muteButton = action("Tắt tiếng") { mute(!muted) }
    private val mixer = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        minimumWidth = dp(232)
        setPadding(dp(12), dp(8), dp(12), dp(8))
        background = fill(Color.rgb(48, 20, 46), 16)
        addView(label("CocoMic").apply {
            minHeight = dp(48)
            gravity = Gravity.CENTER_VERTICAL
            textSize = 17f
            contentDescription = "Thu gọn điều khiển mic CocoMic"
            makeDragHandle(this) { toggle() }
        })
        addView(status)
        addView(level)
        addView(LinearLayout(context).apply {
            addView(muteButton)
            addView(action("Dừng", stop))
        })
        addView(LinearLayout(context).apply {
            addView(action("Mở app", open))
            addView(action("Ẩn nút", hide))
        })
        visibility = View.GONE
    }
    private val root = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        addView(bubble)
        addView(mixer)
        addOnLayoutChangeListener { _, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
            if (!dragging && (right - left != oldRight - oldLeft || bottom - top != oldBottom - oldTop)) reposition()
        }
    }

    fun show(): Boolean {
        if (attached) return true
        if (!Settings.canDrawOverlays(context)) return false
        val limits = limits(dp(56), dp(56))
        params.x = limits.left + overlayOffset(xFraction, limits.width)
        params.y = limits.top + overlayOffset(yFraction, limits.height)
        attached = runCatching { window.addView(root, params) }.isSuccess
        return attached
    }

    fun dismiss() {
        if (attached) runCatching { window.removeViewImmediate(root) }
        attached = false
        dragging = false
        expanded = false
        bubble.visibility = View.VISIBLE
        mixer.visibility = View.GONE
    }

    fun render(state: MicState) {
        muted = state.muted
        val output = state.diagnostics.output.orEmpty()
        val mics = state.room?.mics?.count { it.connection == MicConnection.CONNECTED && it.active && !it.muted }
        val playing = when {
            !state.diagnostics.routeReady -> "Chờ đầu ra"
            state.muted || state.gain == 0 -> "Đang tắt tiếng"
            else -> output
        }
        status.text = if (mics == null) playing else "$playing · $mics mic web"
        level.progress = state.gain
        muteButton.text = if (state.muted) "Bỏ tắt tiếng" else "Tắt tiếng"
        muteButton.isEnabled = state.session == Session.RUNNING && (!state.muted || state.diagnostics.routeReady)
    }

    fun reposition() {
        if (!attached) return
        val bounds = limits()
        move(bounds.left + overlayOffset(xFraction, bounds.width), bounds.top + overlayOffset(yFraction, bounds.height))
    }

    private fun toggle() {
        expanded = !expanded
        bubble.visibility = if (expanded) View.GONE else View.VISIBLE
        mixer.visibility = if (expanded) View.VISIBLE else View.GONE
    }

    @SuppressLint("ClickableViewAccessibility") // Taps call performClick, including the expanded drag handle.
    private fun makeDragHandle(handle: View, click: () -> Unit) {
        val slop = ViewConfiguration.get(context).scaledTouchSlop
        var startX = 0f
        var startY = 0f
        var windowX = 0
        var windowY = 0
        handle.setOnClickListener { click() }
        handle.setOnTouchListener { view, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startX = event.rawX
                    startY = event.rawY
                    windowX = params.x
                    windowY = params.y
                    dragging = false
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - startX
                    val dy = event.rawY - startY
                    if (dragging || abs(dx) > slop || abs(dy) > slop) {
                        dragging = true
                        val bounds = limits()
                        move((windowX + dx.toInt()).coerceIn(bounds.left, bounds.left + bounds.width),
                            (windowY + dy.toInt()).coerceIn(bounds.top, bounds.top + bounds.height))
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (dragging) {
                        val bounds = limits()
                        xFraction = if (params.x - bounds.left < bounds.width / 2) 0f else 1f
                        yFraction = overlayFraction(params.y - bounds.top, bounds.height)
                        preferences.edit().putFloat("x", xFraction).putFloat("y", yFraction).apply()
                        reposition()
                    } else if (event.actionMasked == MotionEvent.ACTION_UP) view.performClick()
                    dragging = false
                }
            }
            true
        }
    }

    private fun move(x: Int, y: Int) {
        if (params.x == x && params.y == y) return
        params.x = x
        params.y = y
        if (runCatching { window.updateViewLayout(root, params) }.isFailure) hide()
    }

    private data class Limits(val left: Int, val top: Int, val width: Int, val height: Int)

    private fun limits(viewWidth: Int = root.width, viewHeight: Int = root.height): Limits {
        val dimensions = if (Build.VERSION.SDK_INT >= 30) {
            val metrics = window.currentWindowMetrics
            val insets = metrics.windowInsets.getInsetsIgnoringVisibility(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            Limits(insets.left, insets.top, metrics.bounds.width() - insets.left - insets.right,
                metrics.bounds.height() - insets.top - insets.bottom)
        } else {
            val screen = context.resources.displayMetrics
            Limits(0, dp(24), screen.widthPixels, screen.heightPixels - dp(48))
        }
        return dimensions.copy(width = (dimensions.width - viewWidth).coerceAtLeast(0),
            height = (dimensions.height - viewHeight).coerceAtLeast(0))
    }

    private fun label(content: String = "") = TextView(context).apply {
        text = content
        setTextColor(Color.WHITE)
    }

    private fun action(label: String, run: () -> Unit) = Button(context).apply {
        text = label
        isAllCaps = false
        setOnClickListener { run() }
    }

    private fun fill(color: Int, radius: Int) = GradientDrawable().apply { setColor(color); cornerRadius = dp(radius).toFloat() }
    private fun dp(value: Int) = (value * density).roundToInt()
}

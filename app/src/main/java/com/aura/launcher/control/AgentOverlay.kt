package com.aura.launcher.control

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.LinearLayout
import android.widget.TextView

/**
 * What the person sees while the agent works: a dark pill at the top with the
 * current step and a ✕ to stop, and a ring wherever it is about to touch.
 *
 * Plain views in accessibility-overlay windows: no permission to draw over
 * apps is needed, and nothing outside the pill takes a touch.
 */
internal class AgentOverlay(private val context: Context) {

    private val wm = context.getSystemService(WindowManager::class.java)
    private var pill: LinearLayout? = null
    private var label: TextView? = null
    private var rings: RingView? = null
    private var pillParams: WindowManager.LayoutParams? = null
    var onStop: (() -> Unit)? = null

    private fun dp(v: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, context.resources.displayMetrics)

    fun show(text: String) {
        if (pill == null) {
            val ink = Color.parseColor("#2B241C")
            val paper = Color.parseColor("#F0E8D8")
            val l = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = GradientDrawable().apply { setColor(ink); cornerRadius = dp(24f) }
                setPadding(dp(18f).toInt(), dp(10f).toInt(), dp(8f).toInt(), dp(10f).toInt())
                elevation = dp(6f)
            }
            val t = TextView(context).apply {
                setTextColor(paper)
                textSize = 14f
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
                setMaxWidth((context.resources.displayMetrics.widthPixels * 0.7f).toInt())
            }
            val stop = TextView(context).apply {
                setText("✕")
                setTextColor(paper)
                textSize = 16f
                setPadding(dp(14f).toInt(), dp(4f).toInt(), dp(10f).toInt(), dp(4f).toInt())
                setOnClickListener { onStop?.invoke() }
            }
            l.addView(t)
            l.addView(stop)
            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT,
            ).apply {
                gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                y = dp(44f).toInt()
            }
            runCatching { wm.addView(l, params) }.onSuccess { pill = l; label = t; pillParams = params }

            val r = RingView(context)
            val ringParams = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT,
            )
            runCatching { wm.addView(r, ringParams) }.onSuccess { rings = r }
        }
        label?.text = text
    }

    fun setVisible(visible: Boolean) {
        val v = if (visible) View.VISIBLE else View.INVISIBLE
        pill?.visibility = v
        rings?.visibility = v
    }

    fun pulse(x: Int, y: Int) = rings?.pulse(x.toFloat(), y.toFloat())

    /**
     * While the agent's own finger is down the pill lets touches through:
     * a tap meant for a search bar under it would otherwise land on the pill.
     */
    fun letTouchesThrough(through: Boolean) {
        val view = pill ?: return
        val params = pillParams ?: return
        val flag = WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        params.flags = if (through) params.flags or flag else params.flags and flag.inv()
        runCatching { wm.updateViewLayout(view, params) }
    }

    fun hide() {
        pill?.let { runCatching { wm.removeView(it) } }
        rings?.let { runCatching { wm.removeView(it) } }
        pill = null
        pillParams = null
        label = null
        rings = null
    }

    /** A ring that grows and fades where the agent touches. */
    private class RingView(context: Context) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = Color.parseColor("#2B241C")
            strokeWidth = context.resources.displayMetrics.density * 3
        }
        private var x = 0f
        private var y = 0f
        private var t = 1f

        fun pulse(px: Float, py: Float) {
            x = px; y = py
            ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 520
                interpolator = DecelerateInterpolator()
                addUpdateListener { t = it.animatedValue as Float; invalidate() }
                start()
            }
        }

        override fun onDraw(canvas: Canvas) {
            if (t >= 1f) return
            val d = resources.displayMetrics.density
            paint.alpha = ((1f - t) * 220).toInt()
            canvas.drawCircle(x, y, d * (10 + 26 * t), paint)
        }
    }
}

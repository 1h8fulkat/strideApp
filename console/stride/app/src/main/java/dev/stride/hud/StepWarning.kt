package dev.stride.hud

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import dev.stride.hud.MainActivity.Companion.TAG

/**
 * "Next phase in 7" over whatever app is in front (fork-merge D11, after
 * Scott-Ain's fork).
 *
 * The point is a HIIT workout run under a film: the belt does the work while
 * a video player fills the screen, and a sprint that arrives with no warning
 * catches somebody mid-stride. The page's own NEXT line is not on the screen
 * then, so the same warning is drawn here, over other apps, for the last
 * [WARN_SEC] seconds of each phase. Owner decision D-2 (14 Dec 2026): HIIT
 * phase changes only, not route or guided grade changes.
 *
 * Only while STRIDE is *not* in front, so it never stacks on the page. It
 * never takes a touch or focus: it sits over a video player at the moment
 * somebody may reach for the treadmill's own keys, and must never be the
 * thing in the way.
 *
 * The fork used TYPE_APPLICATION_OVERLAY and refused below Android 8, which
 * on this console (Android 7.0, API 24) means it never draws. Below API 26
 * the overlay type is TYPE_PHONE, which is what "draw over other apps" grants
 * there. Without the grant it does nothing at all, and a workout is exactly
 * as safe as without the setting: the page shows NEXT whenever it is in front.
 */
class StepWarning(context: Context) {

    companion object {
        const val WARN_SEC = 10
    }

    private val ctx = context.applicationContext
    private val wm = ctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val main = Handler(Looper.getMainLooper())

    private var view: LinearLayout? = null
    private var title: TextView? = null
    private var spec: TextView? = null
    private var count: TextView? = null
    private var shownKey = ""

    private fun dp(v: Float) =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, ctx.resources.displayMetrics).toInt()

    /** Has "draw over other apps" been granted? Below API 23 it is an install-time grant. */
    fun canDraw(): Boolean =
        Build.VERSION.SDK_INT < 23 || android.provider.Settings.canDrawOverlays(ctx)

    /** Call every poll; cheap when nothing changed. Any thread. */
    fun update(label: String?, specText: String, secs: Int) {
        val key = if (label == null) "" else "$label|$specText|$secs"
        if (key == shownKey) return
        shownKey = key
        main.post { if (label == null) hideNow() else showNow(label, specText, secs) }
    }

    fun hide() = update(null, "", 0)

    private fun showNow(label: String, specText: String, secs: Int) {
        if (!canDraw()) return
        if (view == null) {
            try { build() } catch (e: Exception) {
                Log.w(TAG, "step warning: could not draw over other apps", e)
                return
            }
            Log.i(TAG, "step warning: shown over another app — next \"$label\"")
        }
        title?.text = label
        spec?.text = specText
        count?.text = secs.toString()
    }

    private fun hideNow() {
        val v = view ?: return
        try { wm.removeView(v) } catch (_: Exception) {}
        view = null; title = null; spec = null; count = null
    }

    @Suppress("DEPRECATION")
    private fun overlayType(): Int =
        if (Build.VERSION.SDK_INT >= 26) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        else WindowManager.LayoutParams.TYPE_PHONE

    private fun build() {
        val amber = Color.rgb(0xf0, 0xb4, 0x3c)
        val card = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(22f), dp(16f), dp(22f), dp(16f))
            background = GradientDrawable().apply {
                cornerRadius = dp(18f).toFloat()
                setColor(Color.argb(0xf0, 8, 11, 13))
                setStroke(dp(2f), amber)
            }
        }
        val column = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        column.addView(TextView(ctx).apply {
            text = "NEXT PHASE"
            letterSpacing = 0.3f
            setTextColor(amber)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        })
        val t = TextView(ctx).apply {
            setTextColor(Color.rgb(0xee, 0xf3, 0xf4))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 26f)
            maxLines = 1
        }
        val s = TextView(ctx).apply {
            setTextColor(Color.rgb(0xae, 0xbd, 0xc1))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 19f)
        }
        column.addView(t); column.addView(s)
        val c = TextView(ctx).apply {
            setTextColor(amber)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 60f)
            typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
            gravity = Gravity.END
            minWidth = dp(90f)
        }
        card.addView(column, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        card.addView(c)

        val p = WindowManager.LayoutParams(
            dp(460f), WindowManager.LayoutParams.WRAP_CONTENT,
            overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = dp(40f)
        }
        wm.addView(card, p)
        view = card; title = t; spec = s; count = c
    }
}

package rocks.gorjan.gokixp.wp81

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.text.TextUtils
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.res.ResourcesCompat
import rocks.gorjan.gokixp.R

/**
 * The page a hold on Start opens: the apps used recently, most recent first, each with a way
 * to open it and a way to close it, and the shell's own commands underneath.
 */
@SuppressLint("ViewConstructor")
class WP81TaskSwitcher(context: Context, private var palette: WP81Palette) : FrameLayout(context) {

    class Task(val packageName: String, val label: String, val icon: Drawable?, val tinted: Boolean)
    class Command(val label: String, val action: () -> Unit)

    var onOpen: ((String) -> Unit)? = null
    var onClose: ((String) -> Unit)? = null
    var onCloseAll: (() -> Unit)? = null

    private val column = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    private val heading = TextView(context)

    init {
        visibility = GONE
        isClickable = true
        heading.text = "running"
        heading.textSize = 34f
        heading.typeface = ResourcesCompat.getFont(context, R.font.segoeui_light)
        heading.includeFontPadding = false
        heading.setPadding(dp(22), dp(20), dp(22), dp(14))
        val outer = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        outer.addView(heading)
        outer.addView(ScrollView(context).apply { addView(column) },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        addView(outer, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        applyPalette(palette)
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun font(id: Int) = ResourcesCompat.getFont(context, id)

    fun isShowing() = visibility == VISIBLE

    fun show(tasks: List<Task>, commands: List<Command>) {
        column.removeAllViews()
        if (tasks.isEmpty()) {
            // With the service off nothing is being recorded, and "nothing yet" would wait
            // forever. Android turns it off without asking - Samsung does on an app update -
            // so say so, and take the tap straight to the switch.
            val serviceOff = !rocks.gorjan.gokixp.LockScreenAccessibilityService.isServiceEnabled()
            column.addView(TextView(context).apply {
                text = if (serviceOff)
                    "the launcher's accessibility service is off, so no apps are being " +
                        "recorded. tap here to turn it back on."
                else "nothing yet - apps appear here once you open them"
                if (serviceOff) {
                    isClickable = true
                    setOnClickListener {
                        try {
                            context.startActivity(
                                android.content.Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS)
                                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                            )
                        } catch (_: Exception) {}
                    }
                }
                textSize = 15f
                typeface = font(R.font.segoeui_regular)
                setTextColor(palette.foregroundSubtle)
                setPadding(dp(22), dp(4), dp(22), dp(18))
            })
        }
        for (task in tasks) column.addView(taskRow(task))
        if (tasks.isNotEmpty()) column.addView(commandRow("close all") {
            onCloseAll?.invoke()
            dismiss()
        })
        column.addView(TextView(context).apply {
            text = "launcher"
            textSize = 15f
            typeface = font(R.font.segoeui_regular)
            setTextColor(palette.accent)
            setPadding(dp(22), dp(22), dp(22), dp(6))
        })
        for (c in commands) column.addView(commandRow(c.label) { dismiss(); c.action() })
        visibility = VISIBLE
        alpha = 0f
        animate().alpha(1f).setDuration(160).start()
    }

    fun dismiss() {
        if (!isShowing()) return
        animate().alpha(0f).setDuration(120).withEndAction { visibility = GONE }.start()
    }

    private fun taskRow(task: Task): LinearLayout {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(22), dp(6), dp(10), dp(6))
            isClickable = true
            setOnClickListener {
                Haptics.tap(this)
                dismiss()
                onOpen?.invoke(task.packageName)
            }
        }
        TiltEffect.apply(row)
        val square = FrameLayout(context).apply { setBackgroundColor(palette.accent) }
        square.addView(ImageView(context).apply {
            setImageDrawable(task.icon)
            scaleType = ImageView.ScaleType.FIT_CENTER
            if (task.tinted) setColorFilter(Color.WHITE)
        }, LayoutParams(dp(34), dp(34), Gravity.CENTER))
        row.addView(square, LinearLayout.LayoutParams(dp(56), dp(56)))
        row.addView(TextView(context).apply {
            text = task.label.lowercase()
            textSize = 20f
            typeface = font(R.font.segoeui_regular)
            setTextColor(palette.foreground)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            .apply { marginStart = dp(16) })
        val close = ImageView(context).apply {
            setImageDrawable(SvgIcon.fromAsset(context, "custom_icons_8/appbar.close.svg"))
            setColorFilter(palette.foreground)
            setPadding(dp(12), dp(12), dp(12), dp(12))
            isClickable = true
            setOnClickListener {
                Haptics.tap(this)
                onClose?.invoke(task.packageName)
                column.removeView(row)
            }
        }
        row.addView(close, LinearLayout.LayoutParams(dp(48), dp(48)))
        return row
    }

    private fun commandRow(label: String, action: () -> Unit) = TextView(context).apply {
        text = label
        textSize = 20f
        typeface = font(R.font.segoeui_regular)
        setTextColor(palette.foreground)
        setPadding(dp(22), dp(10), dp(22), dp(10))
        isClickable = true
        TiltEffect.apply(this)
        setOnClickListener { Haptics.tap(this); action() }
    }

    fun applyPalette(p: WP81Palette) {
        palette = p
        setBackgroundColor(p.background)
        heading.setTextColor(p.foreground)
    }
}

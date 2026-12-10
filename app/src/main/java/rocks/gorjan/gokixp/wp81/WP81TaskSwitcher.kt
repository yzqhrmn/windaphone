package rocks.gorjan.gokixp.wp81

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.res.ResourcesCompat
import rocks.gorjan.gokixp.R
import kotlin.math.abs

/**
 * The recent apps, as the phone showed them: a row of cards, each a picture of the app as it
 * was left, slid through sideways. Tap one to go back to it; pull one down to close it.
 *
 * The pictures come from [AppSnapshots]. An app with no picture yet - opened before the
 * launcher's accessibility service was on, or since the launcher last restarted - gets its
 * tile instead: its icon on the accent.
 */
@SuppressLint("ViewConstructor")
class WP81TaskSwitcher(context: Context, private var palette: WP81Palette) : FrameLayout(context) {

    class Task(
        val packageName: String,
        val label: String,
        val icon: Drawable?,
        val tinted: Boolean,
        val snapshot: Bitmap? = null
    )

    var onOpen: ((String) -> Unit)? = null
    var onClose: ((String) -> Unit)? = null

    /** Told when the switcher comes up and goes away, so the shell can keep its keys on top. */
    var onShown: ((Boolean) -> Unit)? = null

    private val row = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }
    private val strip = SnapStrip(context).apply {
        isHorizontalScrollBarEnabled = false
        overScrollMode = View.OVER_SCROLL_NEVER
        clipChildren = false
        addView(row, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT))
    }
    private val empty = TextView(context).apply {
        textSize = 17f
        typeface = font(R.font.segoeui_regular)
        gravity = Gravity.CENTER
        setPadding(dp(32), 0, dp(32), 0)
        visibility = GONE
    }

    init {
        visibility = GONE
        isClickable = true
        clipChildren = false
        addView(strip, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(empty, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        applyPalette(palette)
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun font(id: Int) = ResourcesCompat.getFont(context, id)

    fun isShowing() = visibility == VISIBLE

    /** Card width as a share of the screen: the neighbours show at both edges. */
    private fun cardWidth() = (width.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels) * 62 / 100

    fun show(tasks: List<Task>) {
        row.removeAllViews()
        if (tasks.isEmpty()) showEmpty() else empty.visibility = GONE
        val screenW = width.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels
        val screenH = height.takeIf { it > 0 } ?: resources.displayMetrics.heightPixels
        val cardW = cardWidth()
        val cardH = (cardW.toLong() * screenH / screenW).toInt()
        val gap = dp(14)
        // Room either side so the first and last cards can sit in the middle.
        val side = (screenW - cardW) / 2
        row.setPadding(side - gap / 2, 0, side - gap / 2, 0)
        for (task in tasks) row.addView(card(task, cardW, cardH), LinearLayout.LayoutParams(
            cardW + gap, LinearLayout.LayoutParams.WRAP_CONTENT
        ))
        strip.scrollTo(0, 0)
        onShown?.invoke(true)
        visibility = VISIBLE
        alpha = 0f
        scaleX = 1.08f
        scaleY = 1.08f
        animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(180).start()
    }

    private fun showEmpty() {
        // With the service off nothing is being recorded, and "nothing yet" would wait
        // forever. Android turns it off without asking - Samsung does on an app update -
        // so say so, and take the tap straight to the switch.
        val serviceOff = !rocks.gorjan.gokixp.LockScreenAccessibilityService.isServiceEnabled()
        val stuck = serviceOff &&
            rocks.gorjan.gokixp.LockScreenAccessibilityService.isSwitchedOn(context)
        empty.text = when {
            stuck -> "the launcher's accessibility service is switched on but android hasn't " +
                "started it, so no apps are being recorded. tap here, turn it off and on again."
            serviceOff -> "the launcher's accessibility service is off, so no apps are being " +
                "recorded. tap here to turn it back on."
            else -> "no recent apps"
        }
        empty.setOnClickListener(if (!serviceOff) null else View.OnClickListener {
            try {
                context.startActivity(
                    android.content.Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS)
                        .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            } catch (_: Exception) {}
        })
        empty.isClickable = serviceOff
        empty.visibility = VISIBLE
    }

    fun dismiss() {
        if (!isShowing()) return
        animate().alpha(0f).scaleX(1.08f).scaleY(1.08f).setDuration(140)
            .withEndAction { visibility = GONE; scaleX = 1f; scaleY = 1f; onShown?.invoke(false) }.start()
    }

    /** One app: its name over a picture of it. */
    @SuppressLint("ClickableViewAccessibility")
    private fun card(task: Task, cardW: Int, cardH: Int): View {
        val holder = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            clipChildren = false
        }
        val title = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        title.addView(FrameLayout(context).apply {
            setBackgroundColor(palette.accent)
            addView(ImageView(context).apply {
                setImageDrawable(task.icon)
                scaleType = ImageView.ScaleType.FIT_CENTER
                if (task.tinted) setColorFilter(Color.WHITE)
            }, LayoutParams(dp(18), dp(18), Gravity.CENTER))
        }, LinearLayout.LayoutParams(dp(26), dp(26)))
        title.addView(TextView(context).apply {
            text = task.label.lowercase()
            textSize = 15f
            typeface = font(R.font.segoeui_regular)
            setTextColor(palette.foreground)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            includeFontPadding = false
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            .apply { marginStart = dp(8) })
        holder.addView(title, LinearLayout.LayoutParams(cardW, LinearLayout.LayoutParams.WRAP_CONTENT)
            .apply { bottomMargin = dp(8) })

        val face = FrameLayout(context)
        val shot = task.snapshot
        if (shot != null) {
            face.setBackgroundColor(Color.BLACK)
            face.addView(ImageView(context).apply {
                setImageBitmap(shot)
                scaleType = ImageView.ScaleType.CENTER_CROP
            }, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        } else {
            face.setBackgroundColor(palette.accent)
            face.addView(ImageView(context).apply {
                setImageDrawable(task.icon)
                scaleType = ImageView.ScaleType.FIT_CENTER
                if (task.tinted) setColorFilter(Color.WHITE)
            }, LayoutParams(cardW / 3, cardW / 3, Gravity.CENTER))
        }
        holder.addView(face, LinearLayout.LayoutParams(cardW, cardH))

        // Pulled down far enough, the card goes and the app with it. Anything less springs
        // back; a sideways drag is the strip's, and a touch that barely moves is a tap.
        val slop = ViewConfiguration.get(context).scaledTouchSlop
        var downX = 0f
        var downY = 0f
        var pulling = false
        var moved = false
        holder.setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.rawX; downY = e.rawY; pulling = false; moved = false
                    v.animate().cancel()
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - downX
                    val dy = e.rawY - downY
                    if (!pulling && !moved && dy > slop && dy > abs(dx) * 1.2f) {
                        pulling = true
                        v.parent?.requestDisallowInterceptTouchEvent(true)
                    }
                    if (abs(dx) > slop || abs(dy) > slop) moved = true
                    if (pulling) {
                        val travel = dy.coerceAtLeast(0f)
                        v.translationY = travel
                        v.alpha = (1f - travel / (cardH * 1.2f)).coerceIn(0.2f, 1f)
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (pulling) {
                        if (v.translationY > cardH * CLOSE_SHARE) close(task, v)
                        else v.animate().translationY(0f).alpha(1f).setDuration(160).start()
                    } else if (!moved) {
                        Haptics.tap(v)
                        dismiss()
                        onOpen?.invoke(task.packageName)
                    }
                    pulling = false
                    true
                }
                MotionEvent.ACTION_CANCEL -> {
                    v.animate().translationY(0f).alpha(1f).setDuration(160).start()
                    pulling = false
                    true
                }
                else -> false
            }
        }
        return holder
    }

    /** The card falls away, the ones after it close the gap, and the app is closed. */
    private fun close(task: Task, card: View) {
        Haptics.remove(card)
        val slot = card
        card.animate().translationY(height.toFloat()).alpha(0f).setDuration(180).withEndAction {
            val at = row.indexOfChild(slot)
            val step = slot.width
            row.removeView(slot)
            for (i in at until row.childCount) {
                val next = row.getChildAt(i)
                next.translationX = step.toFloat()
                next.animate().translationX(0f).setDuration(200).start()
            }
            onClose?.invoke(task.packageName)
            if (row.childCount == 0) dismiss() else strip.post { strip.snap() }
        }.start()
    }

    fun applyPalette(p: WP81Palette) {
        palette = p
        // Solid: Start showing faintly through it read as tiles lying under the cards.
        setBackgroundColor(p.background)
        empty.setTextColor(p.foregroundSubtle)
    }

    /** A sideways strip that comes to rest with a card in the middle. */
    private inner class SnapStrip(context: Context) : HorizontalScrollView(context) {

        private var lastScrollX = 0
        private var settling = false

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(ev: MotionEvent): Boolean {
            val handled = super.onTouchEvent(ev)
            if (ev.actionMasked == MotionEvent.ACTION_UP || ev.actionMasked == MotionEvent.ACTION_CANCEL) {
                settling = true
                postDelayed(settleCheck, 60)
            }
            return handled
        }

        /** Waits for the fling to stop moving, then lines a card up. */
        private val settleCheck = object : Runnable {
            override fun run() {
                if (!settling) return
                if (scrollX != lastScrollX) {
                    lastScrollX = scrollX
                    postDelayed(this, 40)
                } else {
                    settling = false
                    snap()
                }
            }
        }

        fun snap() {
            val first = row.getChildAt(0) ?: return
            val step = first.width.takeIf { it > 0 } ?: return
            val index = ((scrollX + step / 2) / step).coerceIn(0, row.childCount - 1)
            smoothScrollTo(index * step, 0)
        }
    }

    private companion object {
        /** How far down, as a share of the card, a pull has to go to close the app. */
        const val CLOSE_SHARE = 0.28f
    }
}

package io.github.therepos.stacks

import android.app.Dialog
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.util.concurrent.Executors

/** Colours, shared with Places: white or near-black ground, one amber accent. */
object Th {
    var dark = false
    private fun c(light: Long, night: Long) = (if (dark) night else light).toInt()
    val bg get() = c(0xFFFFFFFF, 0xFF0B0B0C)
    val card get() = c(0xFFFFFFFF, 0xFF141414)
    val text get() = c(0xFF121417, 0xFFF2F2F2)
    val sub get() = c(0xFF565C66, 0xFFB8B8B8)
    val soft get() = c(0xFFF4F5F7, 0xFF141414)
    val chip get() = c(0xFFE9EBEF, 0xFF242424)
    val line get() = c(0xFFE3E5E9, 0xFF2E2E2E)
    val ok get() = c(0xFF127A4A, 0xFF5FD39A)
    val okBg get() = c(0xFFE4F4EC, 0xFF12301F)
    val bad get() = c(0xFFB42318, 0xFFFF8A80)
    val badBg get() = c(0xFFFEE4E2, 0xFF3A1614)
    val scrim get() = c(0x730F1218, 0x99000000)
    const val amber = 0xFFF2B544.toInt()
    const val onAmber = 0xFF2B1E00.toInt()
    val primary get() = if (dark) amber else text
    val onPrimary get() = if (dark) onAmber else 0xFFFFFFFF.toInt()
    fun tone(t: Tone) = when (t) { Tone.OK -> ok; Tone.BAD -> bad; Tone.OFF -> sub }

    private val tilesLight = listOf(0xFFD5E2EF to 0xFF1F4164, 0xFFE4DBEF to 0xFF4C3370, 0xFFF0DDD5 to 0xFF6F3821, 0xFFD8E5D8 to 0xFF29502A)
    private val tilesDark = listOf(0xFF1B2A38 to 0xFFA9C8E6, 0xFF2A2036 to 0xFFCCB3EA, 0xFF35211A to 0xFFEBB8A0, 0xFF1C2B1C to 0xFFA8D3A8)
    /** A steady colour pair for a name, so a stack keeps its colour. */
    fun tile(name: String): Pair<Int, Int> {
        val p = (if (dark) tilesDark else tilesLight)[name.sumOf { it.code } % 4]
        return p.first.toInt() to p.second.toInt()
    }
}

/** Work off the main thread, results back on it. */
object Bg {
    private val pool = Executors.newCachedThreadPool()
    private val main = Handler(Looper.getMainLooper())
    fun <T> run(work: () -> T, done: (Result<T>) -> Unit) {
        pool.execute {
            val r = runCatching(work)
            main.post { done(r) }
        }
    }
    fun later(ms: Long, f: () -> Unit): Runnable = Runnable(f).also { main.postDelayed(it, ms) }
    fun cancel(r: Runnable?) { if (r != null) main.removeCallbacks(r) }
}

fun Throwable.plain(): String = (this as? ApiError)?.message?.takeIf { it.isNotEmpty() } ?: "Something went wrong. Try again."

fun Context.dp(v: Number): Int = (v.toFloat() * resources.displayMetrics.density + 0.5f).toInt()

const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

fun shape(color: Int, radius: Float, stroke: Int? = null, strokeWidth: Int = 1): GradientDrawable = GradientDrawable().apply {
    setColor(color)
    cornerRadius = radius
    if (stroke != null) setStroke(strokeWidth, stroke)
}

fun View.pad(l: Number, t: Number, r: Number, b: Number) = apply { setPadding(context.dp(l), context.dp(t), context.dp(r), context.dp(b)) }

/** Makes a view tappable with the standard press ripple. `radius` rounds the ripple. */
fun <V : View> V.tap(radius: Number = 0, f: () -> Unit): V = apply {
    val mask = shape(0xFFFFFFFF.toInt(), context.dp(radius).toFloat())
    foreground = RippleDrawable(ColorStateList.valueOf(if (Th.dark) 0x33FFFFFF else 0x1F000000), null, mask)
    isClickable = true
    isFocusable = true
    setOnClickListener { f() }
}

fun Context.label(s: CharSequence, sp: Float = 15f, color: Int = Th.text, bold: Boolean = false, mono: Boolean = false): TextView =
    TextView(this).apply {
        text = s
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
        setTextColor(color)
        typeface = when {
            mono -> Typeface.MONOSPACE
            bold -> Typeface.create("sans-serif-medium", Typeface.NORMAL)
            else -> Typeface.create("sans-serif", Typeface.NORMAL)
        }
        includeFontPadding = false
        setLineSpacing(0f, 1.25f)
    }

fun TextView.oneLine() = apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }

fun Context.icon(res: Int, color: Int = Th.text, size: Number = 20): ImageView = ImageView(this).apply {
    setImageResource(res)
    imageTintList = ColorStateList.valueOf(color)
    layoutParams = LinearLayout.LayoutParams(dp(size), dp(size))
    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
}

fun Context.col(vararg views: View?): LinearLayout = LinearLayout(this).apply {
    orientation = LinearLayout.VERTICAL
    views.forEach { if (it != null) addView(it) }
}

fun Context.row(vararg views: View?): LinearLayout = LinearLayout(this).apply {
    orientation = LinearLayout.HORIZONTAL
    gravity = Gravity.CENTER_VERTICAL
    views.forEach { if (it != null) addView(it) }
}

/** Layout shorthand for children of a LinearLayout. */
fun <V : View> V.lay(w: Int = WRAP, h: Int = WRAP, weight: Float = 0f, l: Number = 0, t: Number = 0, r: Number = 0, b: Number = 0): V = apply {
    val c = context
    layoutParams = LinearLayout.LayoutParams(if (w > 0) c.dp(w) else w, if (h > 0) c.dp(h) else h, weight).apply {
        setMargins(c.dp(l), c.dp(t), c.dp(r), c.dp(b))
    }
}

fun Context.gap(h: Number = 0, w: Number = 0): View = View(this).apply { layoutParams = LinearLayout.LayoutParams(dp(w), dp(h)) }

/** The big page title. */
fun Context.title(s: String, sp: Float = 28f) = label(s, sp, Th.text, bold = true).apply { letterSpacing = -0.015f }

/** Small capitals heading above a group. */
fun Context.heading(s: String) = label(s.uppercase(), 12f, Th.sub, bold = true).apply { letterSpacing = 0.08f }.pad(6, 0, 6, 8)

/** A full-width pill button. Primary is filled; secondary is outlined. */
fun Context.button(text: String, iconRes: Int? = null, primary: Boolean = false, onTap: () -> Unit): LinearLayout {
    val fg = if (primary) Th.onPrimary else Th.text
    return row(iconRes?.let { icon(it, fg, 18).lay(18, 18, r = 8) }, label(text, 15f, fg, bold = true)).apply {
        gravity = Gravity.CENTER
        minimumHeight = dp(48)
        background = shape(if (primary) Th.primary else Th.card, dp(24).toFloat(), if (primary) Th.primary else Th.line, dp(1))
        contentDescription = text
        pad(18, 0, 18, 0)
        tap(24, onTap)
    }
}

/** A round 44dp icon button. */
fun Context.roundButton(iconRes: Int, name: String, onTap: () -> Unit): FrameLayout = FrameLayout(this).apply {
    background = shape(Th.card, dp(22).toFloat(), Th.line, dp(1))
    contentDescription = name
    addView(icon(iconRes, Th.text, 18), FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER))
    layoutParams = LinearLayout.LayoutParams(dp(44), dp(44))
    tap(22, onTap)
}

/** A bordered, rounded group of rows. */
fun Context.card(vararg rows: View?): LinearLayout = col().apply {
    background = shape(Th.card, dp(16).toFloat(), Th.line, dp(1))
    clipToOutline = true
    rows.filterNotNull().forEachIndexed { i, v ->
        if (i > 0) addView(View(context).apply { setBackgroundColor(Th.line) }, LinearLayout.LayoutParams(MATCH, dp(1)))
        addView(v)
    }
}

/** The coloured square with a name's first letter. */
fun Context.tile(name: String): TextView {
    val (bgc, fgc) = Th.tile(name)
    return label(name.take(1).uppercase(), 15f, fgc, bold = true).apply {
        gravity = Gravity.CENTER
        background = shape(bgc, dp(10).toFloat())
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }.lay(34, 34, r = 12)
}

/** A list row: optional leading view, a name, an optional second line, a right-hand note, a chevron. */
fun Context.listRow(
    name: String, sub: String? = null, lead: View? = null, note: String? = null, noteColor: Int = Th.sub,
    mono: Boolean = false, chevron: Boolean = true, onLong: (() -> Unit)? = null, onTap: (() -> Unit)? = null,
): LinearLayout {
    val words = col(
        label(name, if (mono) 14f else 16f, Th.text, bold = true, mono = mono).oneLine(),
        sub?.let { label(it, 13f, Th.sub).oneLine().lay(t = 2) },
    ).lay(0, WRAP, 1f)
    return row(
        lead, words,
        note?.let { label(it, 14f, noteColor).lay(l = 8) },
        if (chevron && onTap != null) icon(R.drawable.ic_chevron, Th.sub, 16).lay(16, 16, l = 8) else null,
    ).apply {
        minimumHeight = dp(if (sub == null) 56 else 60)
        pad(14, 8, 12, 8)
        contentDescription = listOfNotNull(name, sub, note).joinToString(", ")
        if (onTap != null) tap(0, onTap)
        if (onLong != null) setOnLongClickListener { onLong(); true }
    }
}

/** A choice pill, as in "All 34 / Problems 3". */
fun Context.pill(text: String, on: Boolean, onTap: () -> Unit): TextView =
    label(text, 14f, if (on) Th.onPrimary else Th.text, bold = true).apply {
        gravity = Gravity.CENTER
        minimumHeight = dp(40)
        background = shape(if (on) Th.primary else Th.card, dp(20).toFloat(), if (on) Th.primary else Th.line, dp(1))
        pad(16, 0, 16, 0)
        isSelected = on
        tap(20, onTap)
    }.lay(WRAP, 40, r = 8)

/** A rounded text field with a label above it. */
class Field(ctx: Context, name: String, hint: String = "", password: Boolean = false, url: Boolean = false, help: String? = null) {
    val input = EditText(ctx).apply {
        setHint(hint)
        setHintTextColor(Th.sub)
        setTextColor(Th.text)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
        background = shape(Th.card, ctx.dp(12).toFloat(), Th.line, ctx.dp(1))
        setPadding(ctx.dp(14), 0, ctx.dp(14), 0)
        minimumHeight = ctx.dp(50)
        isSingleLine = true
        contentDescription = name
        inputType = when {
            password -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            url -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            else -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        }
        if (password) importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_YES
    }
    val view: LinearLayout = ctx.col(
        ctx.label(name, 13f, Th.sub, bold = true).lay(b = 6),
        input.lay(MATCH, 50),
        help?.let { ctx.label(it, 13f, Th.sub).lay(t = 6) },
    )
    val value get() = input.text.toString()
}

/** A scrolling page: a column inside a ScrollView that fills the screen. */
fun Context.page(content: LinearLayout): ScrollView = ScrollView(this).apply {
    isFillViewport = true
    isVerticalScrollBarEnabled = false
    addView(content.pad(16, 14, 16, 24), FrameLayout.LayoutParams(MATCH, WRAP))
}

/** A panel that slides up from the bottom over a dimmed screen. */
class Sheet(private val ctx: Context, title: String) {
    private val dialog = Dialog(ctx, if (Th.dark) android.R.style.Theme_DeviceDefault_NoActionBar else android.R.style.Theme_DeviceDefault_Light_NoActionBar)
    val body: LinearLayout = ctx.col()

    init {
        val head = ctx.row(
            ctx.label(title, 20f, Th.text, bold = true).lay(0, WRAP, 1f),
            ctx.roundButton(R.drawable.ic_close, "Close") { dialog.dismiss() },
        )
        val panel = ctx.col(head, body.lay(MATCH, WRAP, t = 8)).apply {
            val r = ctx.dp(24).toFloat()
            background = GradientDrawable().apply {
                setColor(Th.bg)
                cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
            }
            pad(18, 18, 18, 26)
            isClickable = true
        }
        val scrim = FrameLayout(ctx).apply {
            setBackgroundColor(Th.scrim)
            setOnClickListener { dialog.dismiss() }
            addView(panel, FrameLayout.LayoutParams(MATCH, WRAP, Gravity.BOTTOM))
            // The sheet runs to the very bottom edge; its content stays clear of the system bar.
            setOnApplyWindowInsetsListener { _, insets ->
                val i = insets.getInsets(android.view.WindowInsets.Type.systemBars() or android.view.WindowInsets.Type.ime())
                panel.setPadding(ctx.dp(18), ctx.dp(18), ctx.dp(18), ctx.dp(26) + i.bottom)
                android.view.WindowInsets.CONSUMED
            }
        }
        dialog.setContentView(scrim)
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(0))
            setLayout(MATCH, MATCH)
            clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            @Suppress("DEPRECATION")
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
            // Before Android 15 the bar under the sheet has its own colour: match the sheet.
            @Suppress("DEPRECATION")
            navigationBarColor = Th.bg
            @Suppress("DEPRECATION")
            statusBarColor = 0
        }
    }

    /** Runs when the sheet goes away, however that happens. */
    fun onClose(f: () -> Unit): Sheet = apply { dialog.setOnDismissListener { f() } }
    fun add(v: View): Sheet = apply { body.addView(v) }
    fun show() = dialog.show()
    fun close() = dialog.dismiss()
}

/** An on/off switch drawn like the mocks: amber when on. */
fun Context.toggle(name: String, on: Boolean, onChange: (Boolean) -> Unit): FrameLayout {
    var state = on
    val knob = View(this)
    val track = FrameLayout(this)
    fun paint() {
        track.background = shape(if (state) Th.amber else Th.line, dp(16).toFloat())
        knob.background = shape(if (state) Th.onAmber else Th.card, dp(12).toFloat())
        (knob.layoutParams as FrameLayout.LayoutParams).gravity = Gravity.CENTER_VERTICAL or (if (state) Gravity.END else Gravity.START)
        knob.requestLayout()
        track.contentDescription = "$name, " + (if (state) "on" else "off")
    }
    track.addView(knob, FrameLayout.LayoutParams(dp(24), dp(24)).apply { setMargins(dp(4), 0, dp(4), 0) })
    paint()
    return FrameLayout(this).apply {
        addView(track, FrameLayout.LayoutParams(dp(52), dp(32), Gravity.CENTER))
        layoutParams = LinearLayout.LayoutParams(dp(56), dp(44))
        contentDescription = "$name, " + (if (state) "on" else "off")
        tap(16) {
            state = !state
            paint()
            contentDescription = "$name, " + (if (state) "on" else "off")
            onChange(state)
        }
    }
}

/** A row with a title, a line of help and a switch. */
fun Context.toggleRow(name: String, help: String, on: Boolean, onChange: (Boolean) -> Unit): LinearLayout =
    row(
        col(label(name, 15.5f, Th.text, bold = true), label(help, 13f, Th.sub).lay(t = 2)).lay(0, WRAP, 1f, r = 12),
        toggle(name, on, onChange),
    ).apply { minimumHeight = dp(60) }

/** A short message at the bottom of the screen. */
fun Context.toast(s: String) = android.widget.Toast.makeText(this, s, android.widget.Toast.LENGTH_LONG).show()

package com.didyme.reserve.ui

import com.didyme.reserve.L
import android.app.Activity
import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import com.didyme.reserve.R
import com.didyme.reserve.catalog.Group

/** Les couleurs de Réserve : sombre et clair selon le téléphone, accent vert « stock ». */
class Palette(val dark: Boolean) {
    val bg = if (dark) 0xFF0F1113.toInt() else 0xFFF6F7F6.toInt()
    val card = if (dark) 0xFF171A1D.toInt() else 0xFFFFFFFF.toInt()
    val ink = if (dark) 0xFFE8ECEA.toInt() else 0xFF151917.toInt()
    val muted = if (dark) 0xFF8D9894.toInt() else 0xFF65706B.toInt()
    val line = if (dark) 0xFF252A2D.toInt() else 0xFFDDE2DF.toInt()
    val acc = if (dark) 0xFF5CC4A0.toInt() else 0xFF1E7A5F.toInt()
    val accInk = if (dark) 0xFF06140F.toInt() else 0xFFFFFFFF.toInt()
    val soft = if (dark) 0xFF173029.toInt() else 0xFFDCEFE8.toInt()
    val warn = if (dark) 0xFFE0A44A.toInt() else 0xFFA8670E.toInt()
    val risk = if (dark) 0xFFF07B6E.toInt() else 0xFFB33A2E.toInt()
    val verbatim = if (dark) 0xFFE0662E.toInt() else 0xFFC2410C.toInt()
    val touche = if (dark) 0xFF7F9CFF.toInt() else 0xFF2C55E0.toInt()

    /** Teinte d'une rubrique dans la barre de l'accueil. */
    fun group(g: Group) = when (g) {
        Group.AI -> acc
        Group.SPEECH -> mix(acc, line, 0.45f)
        Group.TRANSLATION -> mix(acc, line, 0.7f)
        Group.VOICE -> mix(acc, line, 0.85f)
        Group.MAP -> mix(acc, muted, 0.6f)
    }

    private fun mix(a: Int, b: Int, t: Float): Int {
        fun ch(s: Int) = (((a shr s) and 255) * (1 - t) + ((b shr s) and 255) * t).toInt() shl s
        return (0xFF shl 24) or ch(16) or ch(8) or ch(0)
    }
}

/** Base des écrans : palette, police, barre d'app, mise en page bord à bord. */
abstract class Screen : Activity() {
    lateinit var p: Palette
    lateinit var font: Typeface
    val density get() = resources.displayMetrics.density
    fun dp(v: Float) = (v * density).toInt()
    fun dp(v: Int) = dp(v.toFloat())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        p = Palette(resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES)
        font = resources.getFont(R.font.atkinson_next)
        com.didyme.reserve.Reserve.downloads(this).restore()
        window.decorView.setBackgroundColor(p.bg)
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = if (p.dark) 0 else
            View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
    }

    /** Installe [content] avec les marges des barres système. */
    fun setScreen(content: View) {
        content.setOnApplyWindowInsetsListener { v, insets ->
            val i = insets.getInsets(WindowInsets.Type.systemBars())
            v.setPadding(i.left, i.top, i.right, i.bottom)
            insets
        }
        setContentView(content)
    }

    // --- Briques ------------------------------------------------------------------------------

    fun text(s: CharSequence, sp: Float = 15f, color: Int = p.ink, bold: Boolean = false) = TextView(this).apply {
        text = s
        textSize = sp
        typeface = Typeface.create(font, if (bold) Typeface.BOLD else Typeface.NORMAL)
        setTextColor(color)
        setLineSpacing(0f, 1.12f)
    }

    fun rounded(color: Int, radius: Float = 14f, stroke: Int = 0) = GradientDrawable().apply {
        setColor(color); cornerRadius = radius * density
        if (stroke != 0) setStroke(dp(1), stroke)
    }

    fun icon(res: Int, color: Int = p.muted, size: Int = 22) = ImageView(this).apply {
        setImageResource(res)
        imageTintList = ColorStateList.valueOf(color)
        layoutParams = LinearLayout.LayoutParams(dp(size), dp(size))
    }

    fun vertical(vararg children: View) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        children.forEach { addView(it) }
    }

    fun horizontal(vararg children: View) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        children.forEach { addView(it) }
    }

    fun scroll(content: View) = ScrollView(this).apply {
        isFillViewport = true
        addView(content)
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
    }

    fun space(w: Int = 0, h: Int = 0, weight: Float = 0f) = View(this).apply {
        layoutParams = LinearLayout.LayoutParams(if (weight > 0) 0 else dp(w), dp(h), weight)
    }

    /** Bouton rond d'icône (barre d'app). */
    fun iconButton(res: Int, desc: String, onClick: (View) -> Unit) = FrameLayout(this).apply {
        addView(icon(res, p.muted, 22).apply { layoutParams = FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER) })
        layoutParams = LinearLayout.LayoutParams(dp(44), dp(44))
        contentDescription = desc
        background = android.graphics.drawable.RippleDrawable(ColorStateList.valueOf(p.line), null, rounded(0xFFFFFFFF.toInt(), 22f))
        setOnClickListener(onClick)
    }

    /** Barre d'app : retour éventuel, titre, sous-titre, actions. */
    fun appBar(title: String, subtitle: String?, back: Boolean, vararg actions: View, big: Boolean = !back): LinearLayout {
        val titles = vertical(text(title, if (big) 26f else 20f, p.ink, true).apply { setSingleLine(); ellipsize = TextUtils.TruncateAt.END })
        if (subtitle != null) titles.addView(text(subtitle, 13f, p.muted).apply { tag = "subtitle" })
        val bar = horizontal()
        bar.setPadding(dp(if (back) 4 else 18), dp(8), dp(6), dp(8))
        if (back) bar.addView(iconButton(R.drawable.ic_back, L("Retour", "Back")) { finish() })
        bar.addView(titles, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(if (back) 2 else 0) })
        actions.forEach { bar.addView(it) }
        return bar
    }

    fun card(vararg children: View) = vertical(*children).apply {
        background = rounded(p.card, 18f, p.line)
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            setMargins(dp(14), dp(4), dp(14), dp(10))
        }
    }

    fun groupHeader(s: String) = text(s.uppercase(), 11.5f, p.muted).apply {
        letterSpacing = 0.08f
        typeface = Typeface.MONOSPACE
        setPadding(dp(20), dp(14), dp(20), dp(4))
    }

    fun divider() = View(this).apply {
        setBackgroundColor(p.line)
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1).apply { marginStart = dp(62) }
    }

    /** Pastille d'app : « V » Verbatim, « T » Touche. */
    fun badge(app: String, size: Int = 18): TextView {
        val name = com.didyme.reserve.Reserve.appName(app)
        val color = when (name) { "Verbatim" -> p.verbatim; "Touche" -> p.touche; else -> p.muted }
        return text(name.take(1), size * 0.55f, 0xFFFFFFFF.toInt(), true).apply {
            gravity = Gravity.CENTER
            background = rounded(color, size * 0.28f)
            layoutParams = LinearLayout.LayoutParams(dp(size), dp(size)).apply { marginStart = dp(4) }
            setLineSpacing(0f, 1f)
            includeFontPadding = false
            contentDescription = name
        }
    }

    enum class Kind { PRIMARY, OUTLINE, DANGER }

    fun button(label: String, kind: Kind = Kind.OUTLINE, onClick: (View) -> Unit) = text(label, 14.5f, when (kind) {
        Kind.PRIMARY -> p.accInk; Kind.DANGER -> p.risk; Kind.OUTLINE -> p.ink
    }, true).apply {
        gravity = Gravity.CENTER
        setPadding(dp(16), dp(11), dp(16), dp(11))
        val shape = when (kind) {
            Kind.PRIMARY -> rounded(p.acc, 24f)
            Kind.DANGER -> rounded(p.bg, 24f, (p.risk and 0x00FFFFFF) or 0x80000000.toInt())
            Kind.OUTLINE -> rounded(p.bg, 24f, p.line)
        }
        background = android.graphics.drawable.RippleDrawable(ColorStateList.valueOf(p.line), shape, null)
        isClickable = true
        setOnClickListener(onClick)
    }

    fun smallButton(label: String, onClick: (View) -> Unit) = text(label, 13f, p.acc, true).apply {
        gravity = Gravity.CENTER
        setPadding(dp(12), dp(6), dp(12), dp(6))
        background = rounded(p.bg, 20f, (p.acc and 0x00FFFFFF) or 0x73000000)
        setOnClickListener(onClick)
    }

    /** Ligne de réglage avec interrupteur. */
    fun switchRow(label: String, sub: String?, checked: Boolean, onChange: (Boolean) -> Unit): LinearLayout {
        val sw = Switch(this).apply {
            isChecked = checked
            thumbTintList = ColorStateList(arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()), intArrayOf(p.accInk, p.muted))
            trackTintList = ColorStateList(arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()), intArrayOf(p.acc, p.line))
            setOnCheckedChangeListener { _, v -> onChange(v) }
        }
        val texts = vertical(text(label, 15f))
        if (sub != null) texts.addView(text(sub, 12.5f, p.muted))
        return horizontal(texts.apply { layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f) }, sw).apply {
            setPadding(dp(18), dp(10), dp(14), dp(10))
            setOnClickListener { sw.toggle() }
        }
    }

    fun groupIcon(g: Group) = when (g) {
        Group.AI -> R.drawable.ic_spark
        Group.SPEECH -> R.drawable.ic_mic
        Group.TRANSLATION -> R.drawable.ic_lang
        Group.VOICE -> R.drawable.ic_voice
        Group.MAP -> R.drawable.ic_map
    }

    /** L'icône carrée d'une ligne de modèle. */
    fun rowIcon(res: Int) = FrameLayout(this).apply {
        background = rounded(p.card, 11f, p.line)
        addView(icon(res, p.muted, 18).apply { layoutParams = FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER) })
        layoutParams = LinearLayout.LayoutParams(dp(36), dp(36)).apply { marginEnd = dp(12) }
    }
}

/** Fine barre de progression arrondie. */
class Bar(ctx: Context, private val track: Int, private val fill: Int) : View(ctx) {
    var fraction = 0f
        set(v) { field = v.coerceIn(0f, 1f); invalidate() }
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val r = RectF()
    override fun onDraw(c: Canvas) {
        val h = height.toFloat()
        r.set(0f, 0f, width.toFloat(), h); paint.color = track; c.drawRoundRect(r, h / 2, h / 2, paint)
        r.right = width * fraction; paint.color = fill; if (fraction > 0) c.drawRoundRect(r, h / 2, h / 2, paint)
    }
}

/** Barre empilée : une part par rubrique. */
class Stack(ctx: Context, private val track: Int) : View(ctx) {
    var parts: List<Pair<Float, Int>> = emptyList()
        set(v) { field = v; invalidate() }
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = android.graphics.Path()
    override fun onDraw(c: Canvas) {
        val h = height.toFloat()
        path.rewind(); path.addRoundRect(RectF(0f, 0f, width.toFloat(), h), h / 2, h / 2, android.graphics.Path.Direction.CW)
        c.save(); c.clipPath(path)
        paint.color = track; c.drawRect(0f, 0f, width.toFloat(), h, paint)
        var x = 0f
        for ((f, color) in parts) { paint.color = color; c.drawRect(x, 0f, x + f * width, h, paint); x += f * width + 2 * resources.displayMetrics.density }
        c.restore()
    }
}

package com.didyme.reserve.ui

import com.didyme.reserve.L
import android.os.Bundle
import android.os.StatFs
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import com.didyme.reserve.Reserve

/**
 * Une app (Verbatim, Touche) demande des modèles qu'elle n'a pas : elle n'a plus le réseau, elle
 * ouvre cette feuille. Rien ne se télécharge sans accord.
 *
 * Intent : action [ACTION_INSTALL], extras [EXTRA_IDS] (identifiants du catalogue) et
 * [EXTRA_PURPOSE] (« Pour lire la traduction à voix haute en espagnol »). Résultat OK si les
 * modèles sont installés ou en file.
 */
class RequestActivity : Screen() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.decorView.setBackgroundColor(0)
        val store = Reserve.store(this)
        val ids = intent.getStringArrayExtra(EXTRA_IDS)?.toList() ?: emptyList()
        val models = ids.mapNotNull { Reserve.model(this, it) }
        val missing = models.filterNot { store.isInstalled(it.id) }
        if (models.isEmpty() || missing.isEmpty()) { setResult(if (models.isEmpty()) RESULT_CANCELED else RESULT_OK); finish(); return }

        val caller = callingPackage ?: referrer?.host ?: ""
        Reserve.learnLabels(this, listOf(caller))
        val app = Reserve.appName(caller)
        val purpose = intent.getStringExtra(EXTRA_PURPOSE)
        val size = missing.sumOf { it.sizeBytes - store.bytesPresent(it) }
        var wifiOnly = Reserve.prefs(this).wifiOnly

        val sheet = vertical().apply {
            background = rounded(p.card, 24f).apply {
                cornerRadii = floatArrayOf(24f, 24f, 24f, 24f, 0f, 0f, 0f, 0f).map { it * density }.toFloatArray()
            }
            setPadding(dp(18), dp(10), dp(18), dp(14))
            isClickable = true
        }
        sheet.addView(View(this).apply {
            background = rounded(p.line, 2f)
            layoutParams = LinearLayout.LayoutParams(dp(36), dp(4)).apply { gravity = Gravity.CENTER_HORIZONTAL; bottomMargin = dp(12) }
        })
        val head = vertical(text(if (missing.size > 1) L("$app demande des modèles", "$app is asking for models") else L("$app demande un modèle", "$app is asking for a model"), 18f, p.ink, true))
        if (!purpose.isNullOrBlank()) head.addView(text(purpose, 13.5f, p.muted))
        sheet.addView(horizontal(badge(caller, 34).apply { (layoutParams as LinearLayout.LayoutParams).marginStart = 0 }, head.apply { setPadding(dp(12), 0, 0, 0) }))

        val items = vertical().apply {
            background = rounded(p.card, 16f, p.line)
            setPadding(dp(14), dp(10), dp(14), dp(10))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { setMargins(0, dp(14), 0, dp(8)) }
        }
        models.forEach { m ->
            val ok = store.isInstalled(m.id)
            items.addView(text(m.title, 15f, if (ok) p.muted else p.ink, !ok))
            items.addView(text(listOf(Format.size(m.sizeBytes), m.subtitle).filter { it.isNotEmpty() }.joinToString(" · ") + if (ok) L(" · déjà installé", " · already installed") else "", 12.5f, p.muted).apply {
                setPadding(0, 0, 0, dp(6))
            })
        }
        sheet.addView(items)
        sheet.addView(switchRow(L("Seulement en Wi-Fi", "Wi-Fi only"), null, wifiOnly) { wifiOnly = it }.apply { setPadding(0, dp(4), 0, dp(4)) })
        val free = StatFs(filesDir.path).availableBytes - size
        sheet.addView(text(L("Place libre après : ${Format.size(free.coerceAtLeast(0))}", "Free space afterwards: ${Format.size(free.coerceAtLeast(0))}"), 13f, if (free < 0) p.risk else p.muted).apply { setPadding(0, dp(4), 0, dp(10)) })
        lateinit var root: FrameLayout
        val later = button(L("Plus tard", "Later")) { setResult(RESULT_CANCELED); finish() }
        val go = button(L("Télécharger ${Format.size(size)}", "Download ${Format.size(size)}"), Kind.PRIMARY) {
            root.visibility = View.INVISIBLE // la question d'une nouvelle version, s'il y en a une, passe devant
            Install.ask(this, missing, anyNetwork = !wifiOnly) { queued -> setResult(if (queued) RESULT_OK else RESULT_CANCELED); finish() }
        }.apply { isEnabled = free >= 0; alpha = if (free >= 0) 1f else .5f }
        sheet.addView(horizontal(later, go).apply {
            later.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8) }
            go.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.4f)
        })

        root = FrameLayout(this).apply {
            setOnClickListener { setResult(RESULT_CANCELED); finish() }
            addView(sheet, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM))
        }
        sheet.setOnApplyWindowInsetsListener { v, insets ->
            val i = insets.getInsets(android.view.WindowInsets.Type.systemBars())
            v.setPadding(dp(18), dp(10), dp(18), dp(14) + i.bottom); insets
        }
        setContentView(root)
    }

    companion object {
        const val ACTION_INSTALL = "com.didyme.reserve.action.INSTALL"
        const val EXTRA_IDS = "ids"
        const val EXTRA_PURPOSE = "purpose"
    }
}

package com.didyme.reserve.ui

import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import com.didyme.reserve.R
import com.didyme.reserve.Reserve
import com.didyme.reserve.store.Transfer

/** Reprendre les modèles de Verbatim : vérification, copie un par un, puis couper son réseau. */
class TransferActivity : Screen() {
    private lateinit var body: LinearLayout
    private val listener = { refresh() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        body = vertical()
        setScreen(vertical(appBar("Reprendre les modèles de Verbatim", "Une seule fois, rien à retélécharger", true), scroll(body)))
    }

    override fun onResume() {
        super.onResume()
        Reserve.transfer(this).addListener(listener)
        refresh()
    }

    override fun onPause() {
        Reserve.transfer(this).removeListener(listener)
        super.onPause()
    }

    private fun dot(state: Int): View = FrameLayout(this).apply {
        // 0 à venir, 1 en cours, 2 fait
        background = when (state) { 2 -> rounded(p.acc, 10f); else -> rounded(p.bg, 10f, if (state == 1) p.acc else p.line) }
        if (state == 2) addView(icon(R.drawable.ic_check, p.accInk, 12).apply { layoutParams = FrameLayout.LayoutParams(dp(12), dp(12), Gravity.CENTER) })
        if (state == 1) addView(View(context).apply { background = rounded(p.acc, 4f); layoutParams = FrameLayout.LayoutParams(dp(7), dp(7), Gravity.CENTER) })
        layoutParams = LinearLayout.LayoutParams(dp(20), dp(20)).apply { topMargin = dp(2); marginEnd = dp(12) }
    }

    private fun stepRow(state: Int, title: String, desc: String, extra: View? = null) {
        val col = vertical(text(title, 15.5f, p.ink, true), text(desc, 13f, p.muted))
        extra?.let { col.addView(it) }
        body.addView(horizontal(dot(state), col.apply { layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f) }).apply {
            gravity = Gravity.TOP; setPadding(dp(20), dp(10), dp(20), dp(10))
        })
    }

    private fun refresh() {
        val t = Reserve.transfer(this)
        val s = t.state
        body.removeAllViews()
        val items = if (s.step == Transfer.Step.IDLE && !t.running) t.pending().map { Transfer.Item(it) } else s.items
        val total = items.sumOf { it.model.sizeBytes }

        if (s.step == Transfer.Step.IDLE && items.isEmpty()) {
            body.addView(text(if (t.source() == null) "Verbatim n'est pas installée sur ce téléphone." else "Verbatim n'a plus de modèle à elle : tout est déjà dans Réserve.", 15f, p.muted).apply {
                setPadding(dp(20), dp(12), dp(20), dp(12))
            })
            return
        }

        // 1. Test de prêt
        stepRow(
            when (s.step) { Transfer.Step.IDLE -> 0; Transfer.Step.CHECK -> 1; else -> if (s.check != null) 2 else 1 },
            "Test de prêt",
            when {
                s.step == Transfer.Step.FAILED && s.items.none { it.finished || it.error != null } -> s.error ?: "Échec"
                s.check != null -> "Verbatim sait lire les modèles prêtés par Réserve."
                else -> "Verbatim doit savoir lire un modèle prêté. S'il échoue, rien n'est déplacé."
            },
        )

        // 2. Transfert
        val done = items.count { it.finished }
        val files = vertical().apply { setPadding(0, dp(6), 0, 0) }
        items.forEach { i ->
            val right = when {
                i.finished -> "${Format.size(i.model.sizeBytes)} ✓"
                i.error != null -> "échec"
                i.done > 0 -> "${i.done * 100 / i.model.sizeBytes.coerceAtLeast(1)} %"
                else -> Format.size(i.model.sizeBytes)
            }
            files.addView(horizontal(text(i.model.title, 12.5f, if (i.finished) p.acc else p.muted).apply {
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }, text(right, 12f, if (i.error != null) p.risk else if (i.finished) p.acc else p.muted).apply { typeface = android.graphics.Typeface.MONOSPACE }))
            i.error?.let { files.addView(text(it, 11.5f, p.risk)) }
        }
        stepRow(
            when (s.step) { Transfer.Step.COPY -> 1; Transfer.Step.DONE -> 2; Transfer.Step.FAILED -> if (done > 0) 1 else 0; else -> 0 },
            if (s.step == Transfer.Step.COPY) "Transfert · ${done + 1} sur ${items.size}" else "Transfert · ${items.size} modèles, ${Format.size(total)}",
            "Copié, vérifié, puis effacé chez Verbatim.",
            files,
        )

        // 3. Couper le réseau
        stepRow(
            if (s.step == Transfer.Step.DONE) 1 else 0,
            "Verbatim sans réseau",
            "Verbatim 0.8 n'a plus la permission Réseau : il n'en a plus besoin. Les modèles qui lui manqueront passeront par Réserve.",
        )

        val biggest = items.filterNot { it.finished }.maxOfOrNull { it.model.sizeBytes } ?: 0
        if (s.step != Transfer.Step.DONE) body.addView(text(
            "Place nécessaire pendant le transfert : ${Format.size(biggest)} de plus que d'habitude, le temps du plus gros fichier. Verbatim reste utilisable ; un modèle en cours de copie est indisponible quelques secondes.",
            12.5f, p.muted,
        ).apply { setPadding(dp(20), dp(10), dp(20), dp(6)) })
        if (s.step == Transfer.Step.FAILED && s.error != null && s.items.any { it.finished || it.error != null }) {
            body.addView(text(s.error, 13f, p.risk).apply { setPadding(dp(20), dp(6), dp(20), dp(6)) })
        }

        body.addView(space(weight = 1f))
        val action = when {
            t.running -> button("Mettre en pause") { t.pause() }
            s.step == Transfer.Step.DONE -> button("Terminé", Kind.PRIMARY) { finish() }
            s.step == Transfer.Step.FAILED || s.items.any { it.finished } -> button("Reprendre", Kind.PRIMARY) { t.start() }
            else -> button("Transférer ${Format.size(total)}", Kind.PRIMARY) { t.start() }
        }
        body.addView(action.apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { setMargins(dp(18), dp(10), dp(18), dp(18)) }
        })
    }
}

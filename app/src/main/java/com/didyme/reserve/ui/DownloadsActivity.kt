package com.didyme.reserve.ui

import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import com.didyme.reserve.R
import com.didyme.reserve.Reserve
import com.didyme.reserve.store.Job
import com.didyme.reserve.store.Phase

/** La file : progression, vitesse, reprise ; ceux terminés depuis l'ouverture de Réserve. */
class DownloadsActivity : Screen() {
    private lateinit var list: LinearLayout
    private lateinit var subtitle: TextView
    private lateinit var pause: android.widget.FrameLayout
    private val main = Handler(Looper.getMainLooper())
    private var pending = false
    private val listener = { if (!pending) { pending = true; main.postDelayed({ pending = false; refresh() }, 250) } }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        list = vertical()
        pause = iconButton(R.drawable.ic_pause, "Tout mettre en pause") {
            val d = Reserve.downloads(this); d.setPaused(!d.isPaused)
        }
        val bar = appBar("Téléchargements", "", true, pause)
        subtitle = bar.findViewWithTag("subtitle")
        val wifi = switchRow("Seulement en Wi-Fi", "Hors Wi-Fi, la file attend. Une app peut demander une exception.", Reserve.prefs(this).wifiOnly) {
            Reserve.prefs(this).wifiOnly = it; Reserve.downloads(this).setPaused(Reserve.downloads(this).isPaused)
        }
        setScreen(vertical(bar, scroll(list), android.view.View(this).apply {
            setBackgroundColor(p.line); layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1)
        }, wifi))
    }

    override fun onResume() {
        super.onResume()
        Reserve.downloads(this).addListener(listener)
        refresh()
    }

    override fun onPause() {
        Reserve.downloads(this).removeListener(listener)
        super.onPause()
    }

    private fun refresh() {
        val d = Reserve.downloads(this)
        val jobs = d.snapshot()
        val running = jobs.filter { it.phase != Phase.FAILED }
        val speed = jobs.sumOf { if (it.phase == Phase.RUNNING) it.speed else 0.0 }
        subtitle.text = when {
            running.isEmpty() -> "Rien en cours"
            d.isPaused -> "${running.size} en pause"
            speed > 0 -> "${running.size} en cours · ${Format.size(speed.toLong())}/s"
            else -> "${running.size} en cours"
        }
        (pause.getChildAt(0) as android.widget.ImageView).setImageResource(if (d.isPaused) R.drawable.ic_play else R.drawable.ic_pause)
        pause.contentDescription = if (d.isPaused) "Reprendre" else "Tout mettre en pause"

        list.removeAllViews()
        if (jobs.isEmpty()) list.addView(text("Aucun téléchargement en cours.", 14f, p.muted).apply { setPadding(dp(20), dp(12), dp(20), dp(8)) })
        jobs.forEachIndexed { i, j -> if (i > 0) list.addView(divider()); list.addView(row(j)) }
        val done = d.finishedJobs()
        if (done.isNotEmpty()) {
            list.addView(groupHeader("Terminés"))
            done.forEachIndexed { i, j ->
                if (i > 0) list.addView(divider())
                list.addView(horizontal(rowIcon(R.drawable.ic_check), vertical(
                    text(j.model.title, 15f, p.ink, true), text("Vérifié · prêt à prêter", 12.5f, p.muted),
                ).apply { layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f) }, text(Format.size(j.model.sizeBytes), 12.5f, p.acc)).apply {
                    setPadding(dp(16), dp(10), dp(16), dp(10))
                })
            }
        }
        list.addView(text("Une coupure ne fait rien perdre : le téléchargement reprend là où il s'était arrêté. Un fichier dont l'empreinte ne correspond pas au catalogue est effacé, jamais prêté.", 12.5f, p.muted).apply {
            setPadding(dp(20), dp(16), dp(20), dp(16))
        })
    }

    private fun row(j: Job): android.view.View {
        val left = j.model.sizeBytes - j.done
        val desc = when (j.phase) {
            Phase.RUNNING -> "${Format.size(j.done)} sur ${Format.size(j.model.sizeBytes)}" + if (j.speed > 1000) " · ${Format.eta((left / j.speed).toLong())} restantes" else ""
            Phase.VERIFYING -> "Vérification de l'empreinte…"
            Phase.WAITING -> "En attente"
            Phase.WAITING_WIFI -> "Attend le Wi-Fi"
            Phase.WAITING_NETWORK -> "Attend le réseau"
            Phase.FAILED -> j.error ?: "Échec"
            Phase.DONE -> "Terminé"
        }
        val mid = vertical(
            text(j.model.title, 15f, p.ink, true),
            text(desc, 12.5f, if (j.phase == Phase.FAILED) p.risk else p.muted),
            Bar(this, p.line, p.acc).apply {
                fraction = if (j.phase == Phase.VERIFYING) 1f else j.done.toFloat() / j.model.sizeBytes
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(4)).apply { topMargin = dp(6) }
            },
        ).apply { layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(10) } }
        val action = if (j.phase == Phase.FAILED) smallButton("Réessayer") { Reserve.downloads(this).retry(j.model.id) }
        else smallButton("Annuler") { Reserve.downloads(this).cancel(j.model.id) }
        return horizontal(rowIcon(groupIcon(j.model.group)), mid, action).apply {
            setPadding(dp(16), dp(10), dp(16), dp(10)); gravity = Gravity.CENTER_VERTICAL
        }
    }
}

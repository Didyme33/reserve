package com.didyme.reserve.ui

import com.didyme.reserve.L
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
        pause = iconButton(R.drawable.ic_pause, L("Tout mettre en pause", "Pause all")) {
            val d = Reserve.downloads(this); d.setPaused(!d.isPaused)
        }
        val bar = appBar(L("Téléchargements", "Downloads"), "", true, pause)
        subtitle = bar.findViewWithTag("subtitle")
        val wifi = switchRow(L("Seulement en Wi-Fi", "Wi-Fi only"), L("Hors Wi-Fi, la file attend. Une app peut demander une exception.", "Off Wi-Fi, the queue waits. An app can ask for an exception."), Reserve.prefs(this).wifiOnly) {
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
            running.isEmpty() -> L("Rien en cours", "Nothing in progress")
            d.isPaused -> L("${running.size} en pause", "${running.size} paused")
            speed > 0 -> L("${running.size} en cours · ${Format.size(speed.toLong())}/s", "${running.size} in progress · ${Format.size(speed.toLong())}/s")
            else -> L("${running.size} en cours", "${running.size} in progress")
        }
        (pause.getChildAt(0) as android.widget.ImageView).setImageResource(if (d.isPaused) R.drawable.ic_play else R.drawable.ic_pause)
        pause.contentDescription = if (d.isPaused) L("Reprendre", "Resume") else L("Tout mettre en pause", "Pause all")

        list.removeAllViews()
        if (jobs.isEmpty()) list.addView(text(L("Aucun téléchargement en cours.", "No download in progress."), 14f, p.muted).apply { setPadding(dp(20), dp(12), dp(20), dp(8)) })
        jobs.forEachIndexed { i, j -> if (i > 0) list.addView(divider()); list.addView(row(j)) }
        val done = d.finishedJobs()
        if (done.isNotEmpty()) {
            list.addView(groupHeader(L("Terminés", "Finished")))
            done.forEachIndexed { i, j ->
                if (i > 0) list.addView(divider())
                list.addView(horizontal(rowIcon(R.drawable.ic_check), vertical(
                    text(j.model.title, 15f, p.ink, true), text(L("Vérifié · prêt à prêter", "Verified · ready to lend"), 12.5f, p.muted),
                ).apply { layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f) }, text(Format.size(j.model.sizeBytes), 12.5f, p.acc)).apply {
                    setPadding(dp(16), dp(10), dp(16), dp(10))
                })
            }
        }
        list.addView(text(L("Une coupure ne fait rien perdre : le téléchargement reprend là où il s'était arrêté. Un fichier dont l'empreinte ne correspond pas au catalogue est effacé, jamais prêté.", "A dropped connection loses nothing: the download resumes where it stopped. A file whose checksum does not match the catalog is deleted, never lent."), 12.5f, p.muted).apply {
            setPadding(dp(20), dp(16), dp(20), dp(16))
        })
    }

    private fun row(j: Job): android.view.View {
        val left = j.model.sizeBytes - j.done
        val desc = when (j.phase) {
            Phase.RUNNING -> "${Format.size(j.done)}" + L(" sur ", " of ") + Format.size(j.model.sizeBytes) + if (j.speed > 1000) " · " + Format.eta((left / j.speed).toLong()) + L(" restantes", " left") else ""
            Phase.VERIFYING -> L("Vérification de l'empreinte…", "Verifying the checksum…")
            Phase.WAITING -> L("En attente", "Waiting")
            Phase.WAITING_WIFI -> L("Attend le Wi-Fi", "Waiting for Wi-Fi")
            Phase.WAITING_NETWORK -> L("Attend le réseau", "Waiting for the network")
            Phase.FAILED -> j.error ?: L("Échec", "Failed")
            Phase.DONE -> L("Terminé", "Done")
        }
        val mid = vertical(
            text(j.model.title, 15f, p.ink, true),
            text(desc, 12.5f, if (j.phase == Phase.FAILED) p.risk else p.muted),
            Bar(this, p.line, p.acc).apply {
                fraction = if (j.phase == Phase.VERIFYING) 1f else j.done.toFloat() / j.model.sizeBytes
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(4)).apply { topMargin = dp(6) }
            },
        ).apply { layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(10) } }
        val action = if (j.phase == Phase.FAILED) smallButton(L("Réessayer", "Retry")) { Reserve.downloads(this).retry(j.model.id) }
        else smallButton(L("Annuler", "Cancel")) { Reserve.downloads(this).cancel(j.model.id) }
        return horizontal(rowIcon(groupIcon(j.model.group)), mid, action).apply {
            setPadding(dp(16), dp(10), dp(16), dp(10)); gravity = Gravity.CENTER_VERTICAL
        }
    }
}

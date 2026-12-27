package com.didyme.reserve.ui

import com.didyme.reserve.L
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.PopupMenu
import com.didyme.reserve.R
import com.didyme.reserve.Reserve
import com.didyme.reserve.catalog.Group
import com.didyme.reserve.catalog.ModelSpec
import com.didyme.reserve.store.Phase

/** Accueil : ce qui est sur le téléphone (ou tout le catalogue), par rubrique. */
class MainActivity : Screen() {
    private enum class Tab { INSTALLED, CATALOG, VERBATIM, TOUCHE }

    private var tab = Tab.INSTALLED
    private lateinit var list: LinearLayout
    private lateinit var summary: LinearLayout
    private lateinit var chips: LinearLayout
    private val main = Handler(Looper.getMainLooper())
    private var pending = false
    private val listener = {
        // Au plus quatre rafraîchissements par seconde pendant un téléchargement.
        if (!pending) { pending = true; main.postDelayed({ pending = false; refresh() }, 250) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val more = iconButton(R.drawable.ic_more, L("Plus", "More")) { showMenu(it) }
        val dl = iconButton(R.drawable.ic_download, L("Téléchargements", "Downloads")) { startActivity(Intent(this, DownloadsActivity::class.java)) }
        summary = vertical()
        chips = horizontal().apply { setPadding(dp(14), dp(2), dp(14), dp(6)) }
        list = vertical()
        val content = vertical(summary, android.widget.HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(chips)
        }, list)
        val footer = horizontal(icon(R.drawable.ic_shield, p.acc, 16), text(if (Reserve.prefs(this).lookups) L("Réseau : huggingface.co pour les modèles · adresses, commerces, stations et Deezer quand Alizée le demande", "Network: huggingface.co for models · addresses, shops, fuel stations and Deezer when Alizée asks")
            else L("Réseau : huggingface.co seulement · chaque fichier vérifié", "Network: huggingface.co only · every file verified"), 12f, p.muted).apply {
            setPadding(dp(8), 0, 0, 0)
        }).apply {
            setPadding(dp(18), dp(10), dp(18), dp(10))
            setBackgroundColor(p.bg)
        }
        setScreen(vertical(appBar("Réserve", L("Modèles pour vos apps", "Models for your apps"), false, dl, more), scroll(content), View(this).apply {
            setBackgroundColor(p.line); layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1)
        }, footer))
        if (Reserve.store(this).let { s -> Reserve.catalog(this).none { s.isInstalled(it.id) } }) tab = Tab.CATALOG
    }

    /** Modèles encore chez Verbatim (lu à chaque retour sur l'écran, hors fil principal). */
    @Volatile private var transferPending: List<ModelSpec> = emptyList()

    override fun onResume() {
        super.onResume()
        Reserve.downloads(this).addListener(listener)
        Reserve.archives(this).addListener(listener)
        refresh()
        Thread {
            val p = Reserve.transfer(this).pending()
            if (p != transferPending) { transferPending = p; main.post { refresh() } }
        }.start()
    }

    override fun onPause() {
        Reserve.downloads(this).removeListener(listener)
        Reserve.archives(this).removeListener(listener)
        super.onPause()
    }

    private fun showMenu(anchor: View) {
        PopupMenu(this, anchor).apply {
            menu.add(0, 1, 0, L("Télécharger seulement en Wi-Fi", "Download on Wi-Fi only")).apply { isCheckable = true; isChecked = Reserve.prefs(this@MainActivity).wifiOnly }
            menu.add(0, 4, 1, L("Répondre aux recherches d’Alizée", "Answer Alizée’s lookups")).apply { isCheckable = true; isChecked = Reserve.prefs(this@MainActivity).lookups }
            menu.add(0, 2, 1, L("Téléchargements", "Downloads"))
            menu.add(0, 3, 2, L("Importer un modèle…", "Import a model…"))
            setOnMenuItemClickListener {
                when (it.itemId) {
                    3 -> Imports.pick(this@MainActivity)
                    4 -> { Reserve.prefs(this@MainActivity).lookups = !it.isChecked; recreate() }
                    1 -> { Reserve.prefs(this@MainActivity).wifiOnly = !it.isChecked; Reserve.downloads(this@MainActivity).setPaused(false) }
                    2 -> startActivity(Intent(this@MainActivity, DownloadsActivity::class.java))
                }
                true
            }
            show()
        }
    }

    @Deprecated("Activity sans AndroidX")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data ?: return
        if (requestCode == Imports.REQ_IMPORT && resultCode == RESULT_OK) Imports.handle(this, uri) { id ->
            startActivity(Intent(this, ModelActivity::class.java).putExtra(ModelActivity.EXTRA_ID, id))
        }
    }

    private fun refresh() {
        val store = Reserve.store(this)
        val catalog = Reserve.catalog(this)
        val installed = catalog.filter { store.isInstalled(it.id) }
        val uses = store.uses().let { u -> val live = Reserve.installedApps(this, u.map { it.app }.toSet()); u.filter { it.app in live } }
            .also { u -> Reserve.learnLabels(this, u.map { it.app }) }
        val jobs = Reserve.downloads(this).snapshot().associateBy { it.model.id }

        // Résumé : place prise, par rubrique, et place évitée (un modèle servi à N apps = N − 1 copies évitées).
        summary.removeAllViews()
        if (installed.isNotEmpty()) {
            val total = installed.sumOf { it.sizeBytes }
            val apps = uses.filter { u -> installed.any { it.id == u.model } }.map { Reserve.appName(it.app) }.distinct()
            val saved = installed.sumOf { m -> m.sizeBytes * (uses.filter { it.model == m.id }.map { Reserve.appName(it.app) }.distinct().size - 1).coerceAtLeast(0) }
            val byGroup = Group.entries.map { g -> g to installed.filter { it.group == g }.sumOf { it.sizeBytes } }.filter { it.second > 0 }
            val stack = Stack(this, p.line).apply {
                parts = byGroup.map { (g, b) -> b.toFloat() / total to p.group(g) }
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(8)).apply { setMargins(0, dp(12), 0, dp(8)) }
            }
            val legend = horizontal().apply {
                byGroup.forEach { (g, b) ->
                    addView(View(this@MainActivity).apply { background = rounded(p.group(g), 2f); layoutParams = LinearLayout.LayoutParams(dp(8), dp(8)).apply { marginEnd = dp(5) } })
                    addView(text("${g.label} ${Format.size(b)}", 12f, p.muted).apply { setPadding(0, 0, dp(12), 0) })
                }
            }
            val head = horizontal(
                text(Format.size(total), 28f, p.ink, true),
                text(L("sur le téléphone", "on the phone"), 13f, p.muted).apply { setPadding(dp(6), dp(6), 0, 0) },
                space(weight = 1f),
                text(when (apps.size) { 0 -> L("aucune app encore", "no app yet"); 1 -> apps[0]; else -> "${apps.size} apps" }, 12.5f, p.acc).apply { maxLines = 1 },
            ).apply { gravity = Gravity.BOTTOM }
            val c = card(head, stack, android.widget.HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(legend) })
            if (saved > 0) c.addView(text(L("${Format.size(saved)} évités : chaque modèle n'existe qu'une fois", "${Format.size(saved)} saved: each model exists only once"), 12.5f, p.acc).apply { setPadding(0, dp(6), 0, 0) })
            c.setPadding(dp(16), dp(14), dp(16), dp(14))
            summary.addView(c)
        } else {
            summary.addView(card(
                text(L("Aucun modèle pour l'instant", "No models yet"), 17f, p.ink, true),
                text(L("Installez ici les modèles dont Verbatim et Touche ont besoin, ou laissez-les vous les demander. Chaque modèle n'existera qu'une fois sur le téléphone.", "Install here the models Verbatim, Touche and Glyphe need, or let them ask you. Each model will exist only once on the phone."), 13.5f, p.muted).apply { setPadding(0, dp(4), 0, 0) },
            ).apply { setPadding(dp(16), dp(14), dp(16), dp(14)) })
        }

        // Verbatim a encore des modèles à elle : proposer de les reprendre (une seule fois).
        val pending = transferPending
        if (pending.isNotEmpty() && !Reserve.transfer(this).running) {
            summary.addView(card(
                text(L("Reprendre les modèles de Verbatim", "Take over Verbatim's models"), 16f, p.ink, true),
                text(L("${pending.size} modèles, ${Format.size(pending.sumOf { it.sizeBytes })}, sont encore rangés dans Verbatim. Les reprendre évite les doublons et rien n'est retéléchargé.", "${pending.size} models, ${Format.size(pending.sumOf { it.sizeBytes })}, are still stored in Verbatim. Taking them over avoids duplicates, and nothing is downloaded again."), 13.5f, p.muted).apply { setPadding(0, dp(4), 0, dp(10)) },
                button(L("Voir le transfert", "See the transfer"), Kind.PRIMARY) { startActivity(Intent(this, TransferActivity::class.java)) },
            ).apply { setPadding(dp(16), dp(14), dp(16), dp(14)); background = rounded(p.soft, 18f) })
        }

        // Onglets.
        chips.removeAllViews()
        fun chip(label: String, t: Tab) = text(label, 13f, if (tab == t) p.acc else p.muted, tab == t).apply {
            setPadding(dp(14), dp(7), dp(14), dp(7))
            background = if (tab == t) rounded(p.soft, 20f) else rounded(p.bg, 20f, p.line)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(8) }
            setOnClickListener { tab = t; refresh() }
        }
        chips.addView(chip(L("Installés · ${installed.size}", "Installed · ${installed.size}"), Tab.INSTALLED))
        chips.addView(chip(L("Catalogue · ${catalog.size}", "Catalog · ${catalog.size}"), Tab.CATALOG))
        chips.addView(chip("Verbatim", Tab.VERBATIM))
        chips.addView(chip("Touche", Tab.TOUCHE))

        // Liste.
        fun usedBy(m: ModelSpec, app: String) = uses.any { it.model == m.id && Reserve.appName(it.app) == app }
        val shown = when (tab) {
            Tab.INSTALLED -> catalog.filter { store.isInstalled(it.id) || jobs.containsKey(it.id) }
            Tab.CATALOG -> catalog
            Tab.VERBATIM -> catalog.filter { usedBy(it, "Verbatim") }
            Tab.TOUCHE -> catalog.filter { usedBy(it, "Touche") }
        }
        list.removeAllViews()
        if (shown.isEmpty()) {
            list.addView(text(when (tab) {
                Tab.INSTALLED -> L("Rien d'installé. L'onglet Catalogue liste tout ce qui peut l'être.", "Nothing installed. The Catalog tab lists everything that can be.")
                Tab.VERBATIM, Tab.TOUCHE -> L("Cette app n'a encore emprunté aucun modèle à Réserve.", "This app has not borrowed any model from Réserve yet.")
                else -> ""
            }, 14f, p.muted).apply { setPadding(dp(20), dp(16), dp(20), dp(16)) })
        }
        for (g in Group.entries) {
            val ms = shown.filter { it.group == g }.sortedWith(compareBy({ it.kind == "tts-data" }, { it.languages.firstOrNull() }, { it.title }))
            if (ms.isEmpty()) continue
            list.addView(groupHeader(g.label))
            ms.forEachIndexed { i, m ->
                if (i > 0) list.addView(divider())
                list.addView(modelRow(m, store.isInstalled(m.id), jobs[m.id], uses.filter { it.model == m.id }.map { it.app }.distinctBy { Reserve.appName(it) }))
            }
        }
        list.addView(space(h = 16))
    }

    private fun modelRow(m: ModelSpec, installed: Boolean, job: com.didyme.reserve.store.Job?, apps: List<String>): View {
        val desc = horizontal(text(listOf(Format.size(m.sizeBytes), m.subtitle).filter { it.isNotEmpty() }.joinToString(" · "), 12.5f, p.muted))
        apps.forEach { desc.addView(badge(it, 16)) }
        val mid = vertical(text(m.title, 15f, p.ink, true).apply { setSingleLine(); ellipsize = android.text.TextUtils.TruncateAt.END }, desc)
        val op = Reserve.archives(this).op?.takeIf { it.model.id == m.id && it.running }
        val trailing: View = when {
            op != null -> text("${if (op.kind == com.didyme.reserve.store.Archives.Kind.EXPORT) "Export" else "Import"} ${op.done * 100 / m.sizeBytes.coerceAtLeast(1)} %", 12.5f, p.muted)
            installed -> text(if (m.replacement != null) L("Installé · remplacé", "Installed · replaced") else L("Installé", "Installed"), 12.5f, if (m.replacement != null) p.warn else p.acc)
            job != null -> vertical(
                text(phaseLabel(job), 12f, if (job.phase == Phase.FAILED) p.risk else p.muted).apply { gravity = Gravity.END },
                Bar(this, p.line, p.acc).apply {
                    fraction = job.done.toFloat() / m.sizeBytes
                    layoutParams = LinearLayout.LayoutParams(dp(56), dp(4)).apply { topMargin = dp(5); gravity = Gravity.END }
                },
            ).apply { gravity = Gravity.END }
            else -> smallButton(L("Installer", "Install")) { Install.ask(this, listOf(m)) }
        }
        return horizontal(rowIcon(groupIcon(m.group)), mid.apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(10) }
        }, trailing).apply {
            setPadding(dp(16), dp(10), dp(16), dp(10))
            background = android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(p.line), null, rounded(0xFFFFFFFF.toInt(), 0f))
            setOnClickListener { startActivity(Intent(this@MainActivity, ModelActivity::class.java).putExtra(ModelActivity.EXTRA_ID, m.id)) }
        }
    }
}

/** Texte court de l'état d'un téléchargement. */
fun phaseLabel(j: com.didyme.reserve.store.Job): String = when (j.phase) {
    Phase.RUNNING -> "${(j.done * 100 / j.model.sizeBytes.coerceAtLeast(1))} %"
    Phase.VERIFYING -> L("Vérification", "Verifying")
    Phase.WAITING -> L("En attente", "Waiting")
    Phase.WAITING_WIFI -> L("Attend le Wi-Fi", "Waiting for Wi-Fi")
    Phase.WAITING_NETWORK -> L("Attend le réseau", "Waiting for the network")
    Phase.FAILED -> L("Échec", "Failed")
    Phase.DONE -> L("Installé", "Installed")
}

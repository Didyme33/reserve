package com.didyme.reserve

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import android.os.Build
import com.didyme.reserve.catalog.Catalog
import com.didyme.reserve.catalog.ModelSpec
import com.didyme.reserve.catalog.Replacements
import com.didyme.reserve.store.Downloads
import com.didyme.reserve.store.Store
import java.io.File

/** Ce que partagent les écrans, le service et le fournisseur (un seul processus). */
object Reserve {
    const val AUTHORITY = "com.didyme.reserve.models"
    const val PERMISSION = "com.didyme.reserve.permission.MODELS"
    val MODELS_URI: Uri = Uri.parse("content://$AUTHORITY/models")

    /** Les apps qui empruntent des modèles, et leur pastille. */
    val APPS = mapOf("com.didyme.verbatim" to "Verbatim", "com.didyme.touche" to "Touche", "com.didyme.glyphe" to "Glyphe", "com.didyme.alizee" to "Alizée")

    private var base: List<ModelSpec>? = null
    private var catalog: List<ModelSpec>? = null
    private var archives: com.didyme.reserve.store.Archives? = null
    private var store: Store? = null
    private var downloads: Downloads? = null
    private var prefs: Prefs? = null
    private var transfer: com.didyme.reserve.store.Transfer? = null

    @Synchronized fun transfer(ctx: Context) = transfer ?: com.didyme.reserve.store.Transfer(ctx.applicationContext).also { transfer = it }

    @Synchronized fun archives(ctx: Context) = archives ?: com.didyme.reserve.store.Archives(ctx.applicationContext).also { archives = it }

    /** Le catalogue tel que publié (sans les modèles faits pour une autre puce), avec ses empreintes vérifiées. */
    @Synchronized fun baseCatalog(ctx: Context): List<ModelSpec> = base ?: Catalog.forDevice(
        Catalog.parse(ctx.assets.open("catalog.json").bufferedReader().use { it.readText() }),
        if (Build.VERSION.SDK_INT >= 31) Build.SOC_MODEL else "",
    ).also { base = it }

    /** Le catalogue en usage : celui publié, avec les versions acceptées à sa place. */
    @Synchronized fun catalog(ctx: Context): List<ModelSpec> = catalog
        ?: Replacements.apply(baseCatalog(ctx), store(ctx).replacements()).also { catalog = it }

    fun model(ctx: Context, id: String) = catalog(ctx).firstOrNull { it.id == id }
    fun baseModel(ctx: Context, id: String) = baseCatalog(ctx).firstOrNull { it.id == id }

    /** Le catalogue en usage est à relire (une version acceptée a été oubliée). */
    @Synchronized fun forget() { catalog = null }

    /** Accepte une autre version de [id] (null : revient à celle du catalogue), et prévient les apps. */
    fun setReplacement(ctx: Context, id: String, r: com.didyme.reserve.catalog.Replacement?) {
        val before = model(ctx, id)
        store(ctx).setReplacement(id, r)
        synchronized(this) { catalog = null }
        // Un téléchargement partiel de l'ancienne version ne servirait à rien.
        before?.let { store(ctx).discardParts(it) }
        notifyModelsChanged(ctx)
    }

    @Synchronized fun store(ctx: Context): Store =
        store ?: Store(File(ctx.applicationContext.noBackupFilesDir, "models"), ctx.applicationContext.assets::open).also { store = it }

    @Synchronized fun downloads(ctx: Context): Downloads =
        downloads ?: Downloads(ctx.applicationContext).also { downloads = it }

    @Synchronized fun prefs(ctx: Context): Prefs = prefs ?: Prefs(ctx.applicationContext).also { prefs = it }

    /** Prévient les apps abonnées (Verbatim, Touche) et les écrans qu'un modèle a changé. */
    fun notifyModelsChanged(ctx: Context) = ctx.contentResolver.notifyChange(MODELS_URI, null)

    /** Nom d'app lisible : « Verbatim » ; sinon le nom que l'app se donne ; sinon son paquet. */
    fun appName(pkg: String) = APPS[pkg.removeSuffix(".debug")] ?: labels[pkg] ?: pkg

    private val labels = java.util.concurrent.ConcurrentHashMap<String, String>()

    /** Les apps encore installées (les usages d'une app désinstallée ne s'affichent plus). */
    fun installedApps(ctx: Context, pkgs: Collection<String>): Set<String> = pkgs.filter { pkg ->
        runCatching { ctx.packageManager.getApplicationInfo(pkg, 0) }.isSuccess
    }.toSet()

    /** Retient le nom affiché des apps qui empruntent (appelé quand on a un contexte). */
    fun learnLabels(ctx: Context, pkgs: Collection<String>) {
        val pm = ctx.packageManager
        for (pkg in pkgs) if (!labels.containsKey(pkg) && APPS[pkg.removeSuffix(".debug")] == null) {
            runCatching { pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString() }.getOrNull()?.let { labels[pkg] = it }
        }
    }
}

class Prefs(ctx: Context) {
    private val sp: SharedPreferences = ctx.getSharedPreferences("reserve", Context.MODE_PRIVATE)
    var wifiOnly: Boolean
        get() = sp.getBoolean("wifi_only", true)
        set(v) = sp.edit().putBoolean("wifi_only", v).apply()
    /** Répondre aux recherches d'Alizée : adresses, stations, émissions. */
    var lookups: Boolean
        get() = sp.getBoolean("lookups", true)
        set(v) = sp.edit().putBoolean("lookups", v).apply()
}

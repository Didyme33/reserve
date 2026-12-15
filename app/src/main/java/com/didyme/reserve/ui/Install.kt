package com.didyme.reserve.ui

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import com.didyme.reserve.Reserve
import com.didyme.reserve.catalog.ModelSpec

/**
 * Lancer des téléchargements depuis un écran : la notification de progression, la question si une
 * version plus récente est sortie, puis la file. [onDone] une fois tout décidé.
 */
object Install {
    fun ask(a: Activity, models: List<ModelSpec>, anyNetwork: Boolean = false, onDone: (queued: Boolean) -> Unit = {}) {
        if (a.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            a.requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
        val d = Reserve.downloads(a)
        var queued = false
        Versions.beforeInstall(a, models, onEach = { d.enqueue(it, anyNetwork); queued = true }, onDone = { onDone(queued) })
    }
}

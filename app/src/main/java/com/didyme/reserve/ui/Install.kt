package com.didyme.reserve.ui

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import com.didyme.reserve.Reserve
import com.didyme.reserve.catalog.ModelSpec

/** Lancer des téléchargements depuis un écran : la notification de progression, puis la file. */
object Install {
    fun ask(a: Activity, models: List<ModelSpec>, anyNetwork: Boolean = false) {
        if (a.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            a.requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
        val d = Reserve.downloads(a)
        models.forEach { d.enqueue(it, anyNetwork) }
    }
}

package com.didyme.reserve.store

import com.didyme.reserve.catalog.Catalog
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Le seul accès au réseau de Réserve : Hugging Face et son réseau de distribution, en HTTPS. Les
 * redirections sont suivies à la main pour vérifier chaque hôte.
 */
object Net {
    fun get(start: String, offset: Long = 0, timeout: Int = 60_000): HttpURLConnection {
        var url = URL(start)
        repeat(8) {
            check(url)
            val c = url.openConnection() as HttpURLConnection
            c.instanceFollowRedirects = false
            c.connectTimeout = 20_000
            c.readTimeout = timeout
            c.setRequestProperty("User-Agent", "Reserve")
            if (offset > 0) c.setRequestProperty("Range", "bytes=$offset-")
            when (c.responseCode) {
                301, 302, 303, 307, 308 -> {
                    val loc = c.getHeaderField("Location") ?: throw IOException("Redirection sans destination")
                    c.disconnect()
                    url = URL(url, loc)
                }
                else -> return c
            }
        }
        throw IOException("Trop de redirections")
    }

    /** POST d'un formulaire (paramètres répétables), réponse en texte. Sans redirection. */
    fun post(target: String, form: List<Pair<String, String>>): String {
        val url = URL(target)
        check(url)
        val c = url.openConnection() as HttpURLConnection
        try {
            c.instanceFollowRedirects = false
            c.connectTimeout = 15_000
            c.readTimeout = 30_000
            c.requestMethod = "POST"
            c.doOutput = true
            c.setRequestProperty("User-Agent", "Reserve")
            c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
            val body = form.joinToString("&") { (k, v) -> URLEncoder.encode(k, "UTF-8") + "=" + URLEncoder.encode(v, "UTF-8") }
            c.outputStream.use { it.write(body.toByteArray()) }
            if (c.responseCode != 200) throw IOException("Hugging Face a répondu ${c.responseCode}")
            return c.inputStream.bufferedReader().use { it.readText() }
        } finally {
            c.disconnect()
        }
    }

    private fun check(url: URL) {
        if (url.protocol != "https" || !Catalog.isAllowedHost(url.host)) throw IOException("Hôte refusé : ${url.host}")
    }
}

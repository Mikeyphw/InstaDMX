package io.github.mikeyphw.instadmx.updater

import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.IOException
import java.util.concurrent.TimeUnit

/** No automatic redirects: validate each destination before opening the connection. */
internal object UpdateHttp {
    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    fun open(url: String): Response {
        var target = url.toHttpUrlOrNull() ?: throw IOException("Invalid release URL")
        repeat(6) {
            if (!UpdateSecurity.allowedTransport(target.toString())) throw IOException("Untrusted release destination")
            val response = client.newCall(Request.Builder().url(target).build()).execute()
            if (response.code !in setOf(301, 302, 303, 307, 308)) return response
            target = response.use { redirect ->
                redirect.header("Location")?.let(target::resolve) ?: throw IOException("Invalid release redirect")
            }
        }
        throw IOException("Too many release redirects")
    }
}

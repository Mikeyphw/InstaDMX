package io.github.mikeyphw.instadmx.media

import com.goldrift.instadm.data.*
import kotlinx.coroutines.*
import org.json.JSONObject
import java.io.File
import java.lang.reflect.Proxy
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

private class DownloadSession(override val mediaCacheDir: File) : SessionBacking {
    @Volatile private var cookies: String? = "fixture"
    override val cookieLocation = "fixture"
    override fun readCookies(): String? = cookies
    override fun saveCookies(cookiesJson: String) { cookies = cookiesJson }
    override fun clearCookies() { cookies = null }
}

private fun backend(download: (File) -> JSONObject): ProtocolBackend = Proxy.newProxyInstance(
    ProtocolBackend::class.java.classLoader, arrayOf(ProtocolBackend::class.java),
) { _, method, args ->
    when (method.name) {
        "downloadMedia", "downloadSharedMedia" -> download(File(args.last() as String))
        "exportCookiesJson" -> ""
        "close" -> null
        else -> error("Unexpected fixture call: ${method.name}")
    }
} as ProtocolBackend

private fun result(size: Int) = JSONObject().put("mime_type", "image/jpeg").put("size_bytes", size)

internal fun runDownloadReliabilityChecks(): Int = runBlocking(Dispatchers.Default) {
    val root = Files.createTempDirectory("idmx-repository-witness").toFile()
    val photo = MessageMedia("image", "https://example.invalid/image.jpg")
    var passed = 0
    suspend fun test(name: String, block: suspend () -> Unit) {
        block(); passed++; println("PASS $name")
    }
    fun dir(name: String) = File(root, name).apply { mkdir() }
    fun noStaging(directory: File) = check(directory.listFiles()!!.none { it.name.endsWith(".download") })
    try {
        test("production repository refuses wrong byte count and retries") {
            val cache = dir("length")
            val calls = AtomicInteger()
            val repository = ProtocolRepository(DownloadSession(cache)) {
                backend { file -> file.writeText("abc"); result(if (calls.incrementAndGet() == 1) 4 else 3) }
            }
            check(runCatching { repository.downloadMedia("t", "m", photo) }.isFailure)
            check(cache.listFiles()!!.isEmpty())
            check(repository.downloadMedia("t", "m", photo).readText() == "abc")
            check(repository.downloadMedia("t", "m", photo).readText() == "abc" && calls.get() == 2)
            noStaging(cache)
        }
        test("production repository cache clear invalidates in-flight publication") {
            val cache = dir("clear")
            val entered = CountDownLatch(1)
            val release = CountDownLatch(1)
            val calls = AtomicInteger()
            val repository = ProtocolRepository(DownloadSession(cache)) {
                backend { file ->
                    if (calls.incrementAndGet() == 1) {
                        entered.countDown(); check(release.await(5, TimeUnit.SECONDS))
                    }
                    file.writeText("abc"); result(3)
                }
            }
            coroutineScope {
                val old = async { runCatching { repository.downloadMedia("t", "m", photo) } }
                try {
                    check(entered.await(5, TimeUnit.SECONDS))
                    repository.clearMediaCache()
                } finally { release.countDown() }
                check(old.await().isFailure && cache.listFiles()!!.isEmpty())
            }
            check(repository.downloadMedia("t", "m", photo).readText() == "abc" && calls.get() == 2)
            noStaging(cache)
        }
        test("cancelled transfer owner removes staging and permits same-key retry") {
            val cache = dir("cancel")
            val entered = CountDownLatch(1)
            val release = CountDownLatch(1)
            val calls = AtomicInteger()
            val repository = ProtocolRepository(DownloadSession(cache)) {
                backend { file ->
                    if (calls.incrementAndGet() == 1) {
                        entered.countDown(); check(release.await(5, TimeUnit.SECONDS))
                    }
                    file.writeText("abc"); result(3)
                }
            }
            coroutineScope {
                val old = launch { repository.downloadMedia("t", "m", photo) }
                try {
                    check(entered.await(5, TimeUnit.SECONDS))
                    old.cancel()
                } finally { release.countDown() }
                old.join()
            }
            check(cache.listFiles()!!.isEmpty())
            check(repository.downloadMedia("t", "m", photo).readText() == "abc" && calls.get() == 2)
            noStaging(cache)
        }
        test("concurrent requests for the same identity share one transfer") {
            val cache = dir("dedup")
            val entered = CountDownLatch(1)
            val release = CountDownLatch(1)
            val calls = AtomicInteger()
            val repository = ProtocolRepository(DownloadSession(cache)) {
                backend { file ->
                    calls.incrementAndGet(); entered.countDown(); check(release.await(5, TimeUnit.SECONDS))
                    file.writeText("abc"); result(3)
                }
            }
            coroutineScope {
                val first = async { repository.downloadMedia("t", "m", photo) }
                val second = async { repository.downloadMedia("t", "m", photo) }
                try { check(entered.await(5, TimeUnit.SECONDS)) } finally { release.countDown() }
                check(first.await() == second.await() && calls.get() == 1)
            }
            noStaging(cache)
        }
        test("session generation change refuses publication from old client") {
            val cache = dir("session")
            val entered = CountDownLatch(1)
            val release = CountDownLatch(1)
            val repository = ProtocolRepository(DownloadSession(cache)) {
                backend { file ->
                    entered.countDown(); check(release.await(5, TimeUnit.SECONDS)); file.writeText("abc"); result(3)
                }
            }
            coroutineScope {
                val old = async { runCatching { repository.downloadMedia("t", "m", photo) } }
                try {
                    check(entered.await(5, TimeUnit.SECONDS))
                    repository.signOut()
                } finally { release.countDown() }
                check(old.await().isFailure && cache.listFiles()!!.isEmpty())
            }
        }
    } finally { root.deleteRecursively() }
    passed
}

package com.goldrift.instadm

import android.app.Application
import android.os.Build
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.decode.GifDecoder
import coil.decode.ImageDecoderDecoder
import coil.disk.DiskCache
import coil.memory.MemoryCache
import com.goldrift.instadm.data.AppLog
import com.goldrift.instadm.data.CdnDiskCacheKeyInterceptor
import com.goldrift.instadm.data.CdnMemoryKeyer
import com.goldrift.instadm.data.ChatStore
import com.goldrift.instadm.data.DiagnosticLog
import com.goldrift.instadm.data.DiagnosticsCollector
import com.goldrift.instadm.data.IMAGE_DISK_CACHE_DIR
import com.goldrift.instadm.data.IMAGE_DISK_CACHE_MAX_BYTES
import com.goldrift.instadm.data.IMAGE_MEMORY_CACHE_PERCENT
import com.goldrift.instadm.data.MailboxSync
import com.goldrift.instadm.data.MediaReader
import com.goldrift.instadm.data.Outbox
import com.goldrift.instadm.data.ProtocolApi
import com.goldrift.instadm.data.ProtocolOutboxSender
import com.goldrift.instadm.data.ProtocolRepository
import com.goldrift.instadm.data.RealtimeRecorder
import com.goldrift.instadm.data.SessionStore
import com.goldrift.instadm.data.SettingsStore
import com.goldrift.instadm.data.db.InstaDmDatabase
import com.goldrift.instadm.service.BackgroundSyncController
import com.goldrift.instadm.service.MessageNotifier
import com.goldrift.instadm.ui.chat.DefaultChatThemeID
import com.goldrift.instadm.ui.chat.InboxState
import com.goldrift.instadm.ui.chat.VoicePlayer
import com.goldrift.instadm.ui.chat.parseChatThemeCatalog
import com.goldrift.instadm.ui.chat.storedChatThemeJson
import com.goldrift.instadm.update.UpdateManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import okhttp3.OkHttpClient

/**
 * Supplies the Coil image loader used for inline thumbnails. Instagram's CDN
 * expects the same browser fingerprint as the Go downloader, so every request
 * carries those headers.
 *
 * It also owns the process-scoped session, repository, and inbox state so a
 * configuration change does not rebuild the Go client or refetch the inbox.
 */
open class InstaDmApplication : Application(), ImageLoaderFactory {
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    val sessionStore by lazy { SessionStore(this) }
    val settings by lazy { SettingsStore.create(this) }
    open val repository: ProtocolApi by lazy { ProtocolRepository(sessionStore, cacheLimit = { settings.current.mediaCacheLimit.bytes }) }

    /** The demo build has no notification permission prompt. */
    open val requestsNotificationPermission: Boolean = true

    /** The demo build never starts realtime watches or WorkManager jobs. */
    open val supportsBackgroundSync: Boolean = true

    /**
     * Fast synchronous session check for the first NavHost destination so cold
     * start does not stall on a blank spinner frame while Keystore decrypts.
     */
    open fun hasInitialSession(): Boolean = sessionStore.hasStoredSession()
    val mediaReader by lazy { MediaReader(this) }
    val database by lazy { InstaDmDatabase.build(this) }
    val chatStore by lazy { ChatStore(database) }
    val mailboxSync by lazy { MailboxSync(repository, chatStore) }
    val messageNotifier by lazy {
        MessageNotifier(this, chatStore, settings = { settings.current })
    }
    val backgroundSync by lazy { BackgroundSyncController(this) }
    val realtimeRecorder by lazy {
        RealtimeRecorder(
            chatStore = chatStore,
            scope = appScope,
            onIncomingMessage = { messageNotifier.enqueue(it) },
            syncThread = { threadId ->
                chatStore.ingestThread(repository.loadThread(threadId))
            },
            syncThreadTheme = { threadId ->
                val threadFbid = chatStore.threadFbid(threadId)
                if (threadFbid.isNotBlank()) {
                    val catalog = parseChatThemeCatalog(repository.loadChatThemes(threadFbid))
                    val active = catalog.activeTheme
                        ?.takeUnless { it.themeId == DefaultChatThemeID }
                    chatStore.updateChatTheme(
                        threadId = threadId,
                        themeId = active?.themeId.orEmpty(),
                        themeJson = storedChatThemeJson(active),
                    )
                }
            },
        ) { mailboxSync.fetchAndStore() }
    }
    val outbox by lazy {
        Outbox(
            db = database,
            chatStore = chatStore,
            sender = ProtocolOutboxSender(repository),
            mediaReader = mediaReader,
            outboxDir = sessionStore.outboxDir,
            mediaCacheDir = sessionStore.mediaCacheDir,
            scope = appScope,
            cacheLimitBytes = { settings.current.mediaCacheLimit.bytes },
            activityGeneration = backgroundSync::activityGeneration,
            onMessageSent = backgroundSync::onSentMessageActivity,
        )
    }
    val inboxState by lazy {
        InboxState(repository, chatStore, mailboxSync, outbox, settings, appScope, mediaReader, this)
    }
    /** Outlives a chat so a voice note can keep playing behind the inbox. */
    val voicePlayer by lazy { VoicePlayer(this) }
    val updates by lazy { UpdateManager(this, appScope) }
    val diagnosticLog by lazy {
        DiagnosticLog(storageFile = noBackupFilesDir.resolve("diagnostics.log"))
    }
    val diagnostics by lazy { DiagnosticsCollector(this, diagnosticLog) }

    override fun onCreate() {
        super.onCreate()
        AppLog.install(diagnosticLog)
        // These are process-scoped so realtime deltas are stored and stale
        // notifications are pruned even when only the foreground service is
        // running; the outbox retries sends interrupted by a previous death.
        if (sessionStore.hasStoredSession()) {
            realtimeRecorder.start()
            messageNotifier.start()
            outbox.start()
        }
        backgroundSync.onProcessStart()
    }

    override fun newImageLoader(): ImageLoader = ImageLoader.Builder(this)
        .components {
            add(CdnMemoryKeyer)
            add(CdnDiskCacheKeyInterceptor)
            // Instagram delivers most stickers as animated WebP. ImageDecoder
            // is the only platform API that animates them (API 28+); the GIF
            // decoder keeps the older fallback path working.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                add(ImageDecoderDecoder.Factory())
            } else {
                add(GifDecoder.Factory())
            }
        }
        .memoryCache {
            MemoryCache.Builder(this)
                .maxSizePercent(IMAGE_MEMORY_CACHE_PERCENT)
                .build()
        }
        .diskCache {
            DiskCache.Builder()
                .directory(cacheDir.resolve(IMAGE_DISK_CACHE_DIR))
                .maxSizeBytes(IMAGE_DISK_CACHE_MAX_BYTES)
                .build()
        }
        // Signed Instagram CDN URLs carry short cache headers tied to the
        // signature window; reusing cached bytes avoids re-fetching identical
        // avatars and thumbnails after a refresh rotates the signature.
        .respectCacheHeaders(false)
        .okHttpClient {
            OkHttpClient.Builder()
                .addInterceptor { chain ->
                    chain.proceed(
                        chain.request().newBuilder()
                            .header("Accept", "image/avif,image/webp,*/*")
                            .header("User-Agent", MEDIA_USER_AGENT)
                            .header("Sec-Fetch-Dest", "image")
                            .header("Sec-Fetch-Mode", "no-cors")
                            .header("Sec-Fetch-Site", "cross-site")
                            .header("sec-ch-ua", MEDIA_SEC_CH_UA)
                            .header("sec-ch-ua-platform", MEDIA_SEC_CH_PLATFORM)
                            .build(),
                    )
                }
                .build()
        }
        .crossfade(true)
        .build()

    private companion object {
        const val MEDIA_USER_AGENT =
            "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) " +
                "Chrome/141.0.0.0 Safari/537.36"
        const val MEDIA_SEC_CH_UA =
            "\"Chromium\";v=\"141\", \"Google Chrome\";v=\"141\", \"Not-A.Brand\";v=\"99\""
        const val MEDIA_SEC_CH_PLATFORM = "\"Linux\""
    }
}

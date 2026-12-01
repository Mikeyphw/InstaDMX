package com.goldrift.instadm

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import com.goldrift.instadm.data.PendingShare
import com.goldrift.instadm.data.SharedContent
import com.goldrift.instadm.service.AppVisibility
import com.goldrift.instadm.service.MessageNotifier
import com.goldrift.instadm.service.VoicePlaybackNotifier
import com.goldrift.instadm.ui.InstaDmApp
import com.goldrift.instadm.ui.theme.InstaDMTheme

class MainActivity : ComponentActivity() {
    private val notificationPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    private var pendingThreadId by mutableStateOf<String?>(null)
    private var pendingShare by mutableStateOf<PendingShare?>(null)
    private var nextShareId: Long = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        nextShareId = savedInstanceState?.getLong(KEY_NEXT_SHARE_ID, 0L) ?: 0L
        pendingShare = restoreShare(savedInstanceState)
        handleNotificationIntent(intent)
        handleShareIntent(intent)
        enableEdgeToEdge()
        setContent {
            val app = application as InstaDmApplication
            val settings = app.settings.current
            val darkTheme = settings.themeMode.isDark(isSystemInDarkTheme())
            SideEffect {
                // enableEdgeToEdge() at startup follows the system theme; a
                // forced in-app theme needs matching bar scrims and icon tint.
                val transparent = Color.TRANSPARENT
                enableEdgeToEdge(
                    statusBarStyle = if (darkTheme) {
                        SystemBarStyle.dark(transparent)
                    } else {
                        SystemBarStyle.light(transparent, transparent)
                    },
                    navigationBarStyle = if (darkTheme) {
                        SystemBarStyle.dark(transparent)
                    } else {
                        SystemBarStyle.light(transparent, transparent)
                    },
                )
            }
            InstaDMTheme(
                darkTheme = darkTheme,
                dynamicColor = settings.dynamicColor,
                chatAppearance = settings.chatAppearance,
            ) {
                InstaDmApp(
                    pendingThreadId = pendingThreadId,
                    onPendingThreadHandled = { pendingThreadId = null },
                    pendingShare = pendingShare,
                    onShareHandled = { pendingShare = null },
                )
            }
        }

        val app = application as InstaDmApplication
        if (app.requestsNotificationPermission &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleNotificationIntent(intent)
        handleShareIntent(intent)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putLong(KEY_NEXT_SHARE_ID, nextShareId)
        val share = pendingShare ?: return
        outState.putLong(KEY_SHARE_ID, share.id)
        outState.putString(KEY_SHARE_TEXT, share.content.text)
        outState.putStringArrayList(
            KEY_SHARE_URIS,
            ArrayList(share.content.uris.map(Uri::toString)),
        )
    }

    override fun onStart() {
        super.onStart()
        AppVisibility.isForeground = true
        VoicePlaybackNotifier.hide(this)
        val app = application as InstaDmApplication
        app.updates.checkIfStale()
        app.backgroundSync.onForeground()
    }

    override fun onStop() {
        AppVisibility.isForeground = false
        val app = application as InstaDmApplication
        if (!isChangingConfigurations) {
            app.backgroundSync.onBackground()
        }
        // A note still going after the app leaves the screen names itself in
        // the shade; a rotation is not leaving.
        val player = app.voicePlayer
        val note = player.nowPlaying
        if (!isChangingConfigurations && player.playing && note != null) {
            VoicePlaybackNotifier.show(this, note)
        }
        super.onStop()
    }

    private fun handleNotificationIntent(intent: Intent?) {
        val threadId = intent?.getStringExtra(MessageNotifier.EXTRA_THREAD_ID)
            ?.takeIf { it.isNotBlank() }
            ?: return
        intent.removeExtra(MessageNotifier.EXTRA_THREAD_ID)
        pendingThreadId = threadId
    }

    private fun handleShareIntent(intent: Intent?) {
        val share = SharedContent.from(intent) ?: return
        nextShareId += 1L
        pendingShare = PendingShare(id = nextShareId, content = share)
        pendingThreadId = null
        // A rotation or relaunch replays the intent; clear it once read so the
        // share is not applied twice.
        if (intent != null) intent.action = null
    }

    private fun restoreShare(state: Bundle?): PendingShare? {
        if (state == null) return null
        val id = state.getLong(KEY_SHARE_ID, 0L)
        if (id <= 0L) return null
        if (id > nextShareId) nextShareId = id
        val text = state.getString(KEY_SHARE_TEXT).orEmpty()
        // shortcut: a content URI restored after process death may have lost its
        // read grant, so sending it then fails with the media error.
        val uris = state.getStringArrayList(KEY_SHARE_URIS).orEmpty().map(Uri::parse)
        val content = SharedContent(text, uris).takeUnless { it.isEmpty } ?: return null
        return PendingShare(id = id, content = content)
    }

    private companion object {
        const val KEY_NEXT_SHARE_ID = "next_share_id"
        const val KEY_SHARE_ID = "share_id"
        const val KEY_SHARE_TEXT = "share_text"
        const val KEY_SHARE_URIS = "share_uris"
    }
}

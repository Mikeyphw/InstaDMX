package com.goldrift.instadm.update

import io.github.mikeyphw.instadmx.updater.UpdateApk
import io.github.mikeyphw.instadmx.updater.UpdateHttp
import io.github.mikeyphw.instadmx.updater.copyVerifiedUpdate
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentSender
import android.content.pm.PackageInstaller
import android.os.Build
import android.provider.Settings
import androidx.core.content.IntentCompat
import androidx.core.net.toUri
import com.goldrift.instadm.InstaDmApplication
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.IOException

/**
 * Streams the release APK straight into a PackageInstaller session, so the
 * bytes are never a second copy on disk and the system owns the confirmation.
 */
object UpdateInstaller {
    private const val SESSION_NAME = "base.apk"

    fun canInstall(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.O ||
            context.packageManager.canRequestPackageInstalls()

    fun openInstallPermission(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val intent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES)
            .setData("package:${context.packageName}".toUri())
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }

    /**
     * Size, HTTPS, and the SHA-256 of the streamed bytes are all that can be
     * checked here: a session's staged APK cannot be read back, so the system
     * installer remains the authority on package id and signer.
     */
    suspend fun install(
        context: Context,
        apk: UpdateApk,
        onSessionReady: suspend (Int) -> Unit,
        onProgress: (sent: Long) -> Unit,
    ) = withContext(Dispatchers.IO) {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(
            PackageInstaller.SessionParams.MODE_FULL_INSTALL,
        )
        params.setAppPackageName(context.packageName)
        val sessionId = installer.createSession(params)
        var committed = false
        try {
            val session = installer.openSession(sessionId)
            try {
                val transferContext = coroutineContext
                UpdateHttp.open(apk.url).use { response ->
                    if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
                    val body = response.body ?: throw IOException("Empty response")
                    val length = body.contentLength()
                    if (length >= 0 && length != apk.size) throw IOException("Unexpected size")
                    session.openWrite(SESSION_NAME, 0, apk.size).use { output ->
                        body.byteStream().use { input ->
                            var lastPercent = -1
                            copyVerifiedUpdate(input, output, apk) { sent ->
                                transferContext.ensureActive()
                                val percent = (sent * 100 / apk.size).toInt()
                                if (percent != lastPercent) {
                                    lastPercent = percent
                                    onProgress(sent)
                                }
                            }
                        }
                        output.flush()
                        session.fsync(output)
                    }
                }
                transferContext.ensureActive()
                onSessionReady(sessionId)
                transferContext.ensureActive()
                session.commit(resultIntentSender(context, sessionId))
                committed = true
            } finally {
                runCatching { session.close() }
            }
        } finally {
            // Also abandon when openSession itself failed after allocation.
            if (!committed) runCatching { installer.abandonSession(sessionId) }
        }
    }

    private fun resultIntentSender(context: Context, sessionId: Int): IntentSender {
        // commit() rejects an immutable PendingIntent on target SDK 35+; the
        // installer writes the result extras into it.
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                PendingIntent.FLAG_MUTABLE
            } else {
                0
            }
        return PendingIntent.getBroadcast(
            context,
            sessionId,
            Intent(context, InstallResultReceiver::class.java),
            flags,
        ).intentSender
    }
}

/**
 * The installer reports back through this non-exported receiver. Only the
 * recorded session can start system confirmation or change updater state.
 */
class InstallResultReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val status = intent.getIntExtra(
            PackageInstaller.EXTRA_STATUS,
            PackageInstaller.STATUS_FAILURE,
        )
        val sessionId = intent.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -1)
        val app = context.applicationContext as? InstaDmApplication ?: return
        if (!app.updates.acceptInstallResult(sessionId, status, intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE))) return
        when (status) {
            PackageInstaller.STATUS_SUCCESS -> Unit
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirmation = IntentCompat.getParcelableExtra(
                    intent,
                    Intent.EXTRA_INTENT,
                    Intent::class.java,
                ) ?: return
                confirmation.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(confirmation)
            }
            else -> Unit
        }
    }
}

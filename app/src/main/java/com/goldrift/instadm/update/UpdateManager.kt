package com.goldrift.instadm.update

import io.github.mikeyphw.instadmx.updater.UpdateApk
import io.github.mikeyphw.instadmx.updater.UpdateHttp
import io.github.mikeyphw.instadmx.updater.UpdateSecurity
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInstaller
import android.os.Build
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import com.goldrift.instadm.InstaDmApplication
import com.goldrift.instadm.R
import io.github.mikeyphw.instadmx.settings.readBoundedUtf8
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException

sealed interface UpdateState {
    data object Idle : UpdateState
    data object Checking : UpdateState
    data class Available(val update: UpdateManifest, val apk: UpdateApk) : UpdateState
    data class Downloading(
        val update: UpdateManifest,
        val apk: UpdateApk,
        val fraction: Float,
    ) : UpdateState
    data object Installing : UpdateState
    data class Failed(val message: String?) : UpdateState
}

/** Process-scoped updater state; the check runs at most once a day in the foreground. */
class UpdateManager(
    app: InstaDmApplication,
    private val scope: CoroutineScope,
) {
    private val context: Context = app.applicationContext
    private val settings = app.settings
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private var job: Job? = null
    private var installAttempt = 0L

    private val packageInfo = runCatching {
        context.packageManager.getPackageInfo(context.packageName, 0)
    }.getOrNull()

    val installedVersionName: String = packageInfo?.versionName.orEmpty()

    private val installedVersionCode: Long = packageInfo?.let { info ->
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            info.longVersionCode
        } else {
            @Suppress("DEPRECATION")
            info.versionCode.toLong()
        }
    } ?: 0L

    /** Debug and demo builds can't install the release APK over themselves. */
    private val canSelfUpdate: Boolean =
        context.packageName == "io.github.mikeyphw.instadmx" && packageInfo != null &&
            (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) == 0

    /**
     * A found update outlives the process, so a restart inside the same day does
     * not forget it until tomorrow's check.
     */
    private var lastFound by mutableStateOf(
        if (canSelfUpdate) {
            prefs.getString(KEY_PENDING, null)
                ?.let(UpdateManifest::parse)
                ?.takeIf { it.isNewerThan(installedVersionCode) }
                ?.let { update ->
                    update.apkFor(Build.SUPPORTED_ABIS.toList())
                        ?.let { UpdateState.Available(update, it) }
                }
        } else {
            null
        },
    )

    /** The update itself outlives check and install results, so its row can reopen. */
    val pendingUpdate: UpdateState.Available?
        get() = lastFound

    private fun recoverInstallSession(): Int? {
        val id = prefs.getInt(KEY_INSTALL_SESSION, -1)
        if (!canSelfUpdate || id < 0) return null
        val installer = context.packageManager.packageInstaller
        val info = runCatching { installer.getSessionInfo(id) }.getOrNull() ?: return null
        if (info.installerPackageName != context.packageName || info.appPackageName != context.packageName) return null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !info.isSealed) {
            // A process death between recording and commit left an uncommitted own session.
            runCatching { installer.abandonSession(id) }
            prefs.edit { remove(KEY_INSTALL_SESSION) }
            return null
        }
        return id
    }

    private var activeSessionId: Int? = recoverInstallSession()

    var state by mutableStateOf<UpdateState>(if (activeSessionId != null) UpdateState.Installing else lastFound ?: UpdateState.Idle)
        private set

    var badgeSeenVersionCode by mutableLongStateOf(prefs.getLong(KEY_BADGE_SEEN, 0L))
        private set

    fun checkIfStale() {
        // A terminal callback may have been lost during process death. Reconcile
        // an absent session on foreground return, but not an in-flight commit.
        if (state is UpdateState.Installing && job?.isActive != true && activeSessionId != null && recoverInstallSession() == null) {
            clearInstallSession()
            state = lastFound ?: UpdateState.Idle
        }
        if (!canSelfUpdate || !settings.current.autoCheckUpdates) return
        if (System.currentTimeMillis() - prefs.getLong(KEY_LAST_CHECK, 0L) in 0 until CHECK_INTERVAL_MS) {
            return
        }
        check(manual = false)
    }

    fun checkNow() = check(manual = true)

    fun install() {
        if (!canSelfUpdate || !UpdateInstaller.canInstall(context) ||
            state is UpdateState.Checking || state is UpdateState.Downloading || state is UpdateState.Installing
        ) return
        val available = state as? UpdateState.Available ?: lastFound ?: return
        if (!available.update.isNewerThan(installedVersionCode)) return
        val attempt = ++installAttempt
        clearInstallSession()
        state = UpdateState.Downloading(available.update, available.apk, 0f)
        job = scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    UpdateInstaller.install(context, available.apk, onSessionReady = { sessionId ->
                        withContext(Dispatchers.Main.immediate) {
                            // Record before commit; an installer result may arrive before it returns.
                            if (attempt != installAttempt) throw CancellationException("Stale install attempt")
                            if (!prefs.edit().putInt(KEY_INSTALL_SESSION, sessionId).commit()) {
                                throw IOException("Could not record install session")
                            }
                            activeSessionId = sessionId
                            state = UpdateState.Installing
                        }
                    }) { sent ->
                        val fraction = sent.toFloat() / available.apk.size
                        scope.launch {
                            if (attempt == installAttempt && state is UpdateState.Downloading) {
                                state = UpdateState.Downloading(available.update, available.apk, fraction.coerceIn(0f, 1f))
                            }
                        }
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                if (attempt == installAttempt && (state is UpdateState.Downloading || state is UpdateState.Installing)) {
                    clearInstallSession()
                    state = UpdateState.Failed(failure.message ?: context.getString(R.string.updates_install_failed))
                }
            }
        }
    }

    fun markBadgeSeen() {
        val versionCode = versionToMarkSeen(pendingUpdate) ?: return
        badgeSeenVersionCode = versionCode
        prefs.edit { putLong(KEY_BADGE_SEEN, versionCode) }
    }

    private fun clearInstallSession() {
        activeSessionId = null
        prefs.edit { remove(KEY_INSTALL_SESSION) }
    }

    /** Bind callbacks to our recorded installer session, including after process recreation. */
    fun acceptInstallResult(sessionId: Int, status: Int, message: String?): Boolean {
        if (!canSelfUpdate || sessionId < 0 || sessionId != prefs.getInt(KEY_INSTALL_SESSION, -1)) return false
        if (activeSessionId != null && activeSessionId != sessionId) return false
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            if (activeSessionId != sessionId) return false
            return true
        }
        clearInstallSession()
        if (status == PackageInstaller.STATUS_SUCCESS) {
            lastFound = null
            prefs.edit { remove(KEY_PENDING) }
            state = UpdateState.Idle
        } else {
            state = UpdateState.Failed(message ?: context.getString(R.string.updates_install_failed))
        }
        return true
    }

    private fun check(manual: Boolean) {
        if (state is UpdateState.Checking || state is UpdateState.Downloading ||
            state is UpdateState.Installing
        ) {
            return
        }
        if (!canSelfUpdate) {
            if (manual) state = UpdateState.Failed(context.getString(R.string.updates_unsupported))
            return
        }
        // Stamped before the request so a failing network also waits a day.
        prefs.edit { putLong(KEY_LAST_CHECK, System.currentTimeMillis()) }
        job?.cancel()
        state = UpdateState.Checking
        job = scope.launch {
            val result = try {
                Result.success(withContext(Dispatchers.IO) { fetch() })
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                Result.failure(failure)
            }
            state = result.fold(
                onSuccess = { next ->
                    lastFound = next as? UpdateState.Available
                    next
                },
                onFailure = {
                    if (manual) {
                        UpdateState.Failed(
                            it.message ?: context.getString(R.string.updates_check_failed),
                        )
                    } else {
                        // A failed automatic check keeps whatever it already knew.
                        lastFound ?: UpdateState.Idle
                    }
                },
            )
        }
    }

    private fun fetch(): UpdateState {
        UpdateHttp.open(UpdateManifest.URL).use { response ->
            if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
            val body = response.body ?: throw IOException("Empty response")
            if (body.contentLength() > UpdateSecurity.MAX_MANIFEST_BYTES) throw IOException("Manifest exceeds byte limit")
            val json = body.byteStream().use { readBoundedUtf8(it, UpdateSecurity.MAX_MANIFEST_BYTES) }
            val update = UpdateManifest.parse(json) ?: throw IOException("Malformed manifest")
            val apk = update.apkFor(Build.SUPPORTED_ABIS.toList()) ?: run {
                prefs.edit { remove(KEY_PENDING) }
                return UpdateState.Idle
            }
            return if (update.isNewerThan(installedVersionCode)) {
                prefs.edit { putString(KEY_PENDING, json) }
                UpdateState.Available(update, apk)
            } else {
                prefs.edit { remove(KEY_PENDING) }
                UpdateState.Idle
            }
        }
    }

    private companion object {
        const val PREFS = "instadm.updates"
        const val KEY_BADGE_SEEN = "badge_seen_version_code"
        const val KEY_LAST_CHECK = "last_check_at"
        const val KEY_PENDING = "pending_manifest"
        const val KEY_INSTALL_SESSION = "active_install_session"
        const val CHECK_INTERVAL_MS = 24 * 60 * 60 * 1000L
    }
}

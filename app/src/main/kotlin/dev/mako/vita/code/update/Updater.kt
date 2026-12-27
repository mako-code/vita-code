package dev.mako.vita.code.update

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import androidx.core.content.IntentCompat
import androidx.core.content.edit
import dev.mako.vita.code.BuildConfig
import dev.mako.vita.code.VitaApp
import dev.mako.vita.code.composer.holdsRecording
import dev.mako.vita.code.composer.writingNow
import dev.mako.vita.code.settings.AppUpdateMode
import dev.mako.vita.code.settings.AppUpdates
import dev.mako.vita.code.settings.AppUpdateState
import dev.mako.vita.code.settings.UpdateMode
import dev.mako.vita.code.settings.UpdateProblem
import dev.mako.vita.code.settings.UpdateStage
import dev.mako.vita.code.settings.compareVersions
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient

/** One writer for metadata, the private partial file and the installer, including work after process death. */
internal class Updater(private val app: VitaApp, private val github: GitHub = GitHub(), private val clock: () -> Long = System::currentTimeMillis) : AppUpdates {
    private val lock = Mutex()
    private val graph = app.graph
    private val version = BuildConfig.VERSION_NAME
    private val prefs = app.getSharedPreferences("updates", Context.MODE_PRIVATE)
    private val apk = File(app.noBackupFilesDir, "update.apk")
    private val mode get() = graph.prefs[AppUpdateMode]
    private val manager get() = app.packageManager
    private val variant = Apk.forAbi(Build.SUPPORTED_ABIS.firstOrNull())
    @Volatile private var found: Found? = null
    private var loaded = false
    private val release get() = found?.release
    private val lastSuccess get() = prefs.getLong("success", 0)
    private val stale get(): Boolean {
        val now = clock()
        val since = lastSuccess.takeIf { it > 0 } ?: prefs.getLong("first", now)
        return now - since !in 0 until Fortnight
    }
    private val refusedVersion get() = prefs.getString("failed", null)
    private val refusal get() = refusedVersion?.let { prefs.getString("failed.$it", null) }?.let { reason -> UpdateProblem.entries.find { it.name == reason } }

    private fun waitTime() = nextCheck(clock(), lastSuccess, prefs.getLong("limit", 0), prefs.getLong("retry", 0))
    override val state = MutableStateFlow(AppUpdateState(version))
    private var session: Int
        get() = prefs.getInt("session", -1)
        set(value) { prefs.edit(commit = true) { putInt("session", value) } }

    // Only read or written on the main thread.
    var screen: (() -> UpdatePlace)? = null
    private var left: UpdatePlace? = null

    fun start() {
        app.scope.launch(Dispatchers.IO) {
            var initial = true
            graph.prefs.flow(AppUpdateMode).collect { choice ->
                app.schedule(choice)
                lock.withLock {
                    load()
                    if (choice == UpdateMode.Off) {
                        if (!initial && session < 0) forget()
                    } else if (clock() - lastSuccess in 0 until SixHours) offer()
                }
                if (!initial && choice != UpdateMode.Off && app.watch.inFront) look()
                initial = false
            }
        }
    }

    private fun load() {
        if (loaded) return
        loaded = true
        val old = prefs.getInt("code", BuildConfig.VERSION_CODE)
        found = prefs.getString("found", null)?.let(::readSnapshot)
        if (old != BuildConfig.VERSION_CODE) {
            val installed = release?.takeIf { it.version == version && old < BuildConfig.VERSION_CODE }
            prefs.edit(commit = true) {
                putString("lines", installed?.lines?.joinToString("\n"))
                remove("notes")
                putBoolean("updated", installed != null)
                remove("retry")
                remove("failed")
            }
            session = -1
            forget()
        }
        // Old refusals could come from a listing alone. There is no proof a file was downloaded.
        prefs.edit { putInt("code", BuildConfig.VERSION_CODE); remove("refused"); remove("reason") }
        release?.let {
            if (it.apk != variant && !(variant == Apk.Arm32 && it.apk == Apk.Universal)) forget()
        }
        val update = release
        if (update == null) apk.delete()
        show(when {
            prefs.getLong("limit", 0) > clock() -> UpdateProblem.Limit
            prefs.getBoolean("missing", false) -> UpdateProblem.Missing
            else -> null
        })
        // Old sessions cannot be resumed without their original confirmation. The verified APK stays here.
        manager.packageInstaller.mySessions.forEach { abandon(it.sessionId) }
        if (session >= 0) session = -1
        if (update != null && apk.length() == update.size) checkFile(update)
    }

    private fun checkFile(update: Release): Boolean = try {
        manager.verify(apk, update, app.packageName)
        ready()
        true
    } catch (e: Refused) {
        refuse(update, e.reason)
        false
    }

    private fun show(problem: UpdateProblem? = null) {
        val update = release
        val notes = update?.lines ?: prefs.getString("lines", null)?.takeIf(String::isNotEmpty)?.lines().orEmpty()
        state.value = AppUpdateState(version, update?.version, update?.size ?: 0, apk.length(),
            problem = refusal ?: problem, refusedVersion = refusedVersion, notes = notes,
            updated = prefs.getBoolean("updated", false), checked = found != null,
            lastSuccess = lastSuccess.takeIf { it > 0 }, stale = stale)
    }

    private fun forget(problem: UpdateProblem? = null) {
        apk.delete()
        found = null
        prefs.edit { remove("found"); remove("blocked"); putBoolean("missing", problem == UpdateProblem.Missing) }
        app.clearNotice()
        show(problem)
    }

    private fun ready(problem: UpdateProblem? = null) {
        val allowed = manager.canRequestPackageInstalls()
        state.update { it.copy(stage = if (allowed) UpdateStage.Ready else UpdateStage.Permission, problem = problem, confirmation = null) }
    }

    /** Only verification of a complete local APK can exclude its exact version on later checks. */
    private fun refuse(update: Release, reason: UpdateProblem) {
        prefs.edit(commit = true) {
            putString("failed", update.version)
            putString("failed.${update.version}", reason.name)
            remove("found")
        }
        forget(reason)
    }

    private fun offer() {
        val update = release ?: return
        if (session >= 0 || prefs.getString("blocked", null) == update.digest || prefs.getLong("limit", 0) > clock()) return
        when (mode) {
            UpdateMode.Off -> Unit
            UpdateMode.Notify -> if (prefs.getString("notified", null) != update.digest && app.notifyUpdate(update)) {
                prefs.edit { putString("notified", update.digest) }
            }
            UpdateMode.Wifi -> if (state.value.stage !in listOf(UpdateStage.Ready, UpdateStage.Permission)) app.transfer(update, automatic = true)
        }
    }

    suspend fun foreground() {
        while (true) delay(look().coerceAtLeast(60_000))
    }

    override fun check() { app.scope.launch { look(manual = true) } }

    suspend fun look(manual: Boolean = false): Long = withContext(Dispatchers.IO) {
        lock.withLock {
            load()
            if (session >= 0 || !manual && mode == UpdateMode.Off) return@withLock SixHours
            val now = clock()
            val wait = waitTime()
            if (prefs.getLong("limit", 0) > now || !manual && wait > 0) {
                state.update { it.copy(stale = stale) }
                return@withLock wait
            }
            prefs.edit {
                if (!prefs.contains("first")) putLong("first", now)
                putLong("retry", now + Retry)
            }
            val before = state.value
            state.value = before.copy(stage = UpdateStage.Checking, problem = refusal)
            try {
                val latest = github.find(version, variant, found, manual = manual) { prefs.contains("failed.$it") }
                if (latest.release?.digest != release?.digest || latest.tag != found?.tag) forget()
                prefs.edit(commit = true) {
                    putLong("success", clock())
                    remove("retry")
                    remove("missing")
                    // A previously rejected build might since have been installed by another route.
                    if (compareVersions(latest.tag, version) > 0 && prefs.contains("failed.${latest.tag}")) {
                        putString("failed", latest.tag)
                    } else remove("failed")
                    putString("found", latest.snapshot())
                }
                found = latest
                show()
                if (release != null && apk.length() == release?.size) {
                    val update = checkNotNull(release)
                    if (checkFile(update) && !manual && !app.watch.inFront) install(update, true)
                }
                offer()
            } catch (_: Missing) {
                // A private feed is unlikely to reappear within minutes. Manual checks still bypass this.
                prefs.edit { putLong("retry", now + SixHours) }
                forget(UpdateProblem.Missing)
            } catch (e: RateLimit) {
                prefs.edit { putLong("limit", e.until) }
                state.value = before.copy(problem = refusal ?: UpdateProblem.Limit, stale = stale)
            } catch (e: Refused) {
                forget(e.reason)
            } catch (_: IOException) {
                state.value = before.copy(problem = refusal ?: UpdateProblem.Offline, stale = stale)
            } finally {
                if (state.value.stage == UpdateStage.Checking) state.value = before
            }
            waitTime()
        }
    }

    override fun download() {
        val update = release ?: return
        // A second tap would replace the transfer that has just begun.
        if (state.value.stage == UpdateStage.Downloading) return
        if (prefs.getLong("limit", 0) > clock()) {
            state.update { it.copy(problem = UpdateProblem.Limit) }
            return
        }
        app.clearNotice()
        val connected = app.getSystemService(ConnectivityManager::class.java).activeNetwork != null
        state.update { if (connected) it.copy(stage = UpdateStage.Downloading, problem = null) else it.copy(problem = UpdateProblem.Interrupted) }
        app.transfer(update, automatic = false)
    }

    /** Bind automatic downloads to the Wi-Fi network. Even a change while reading cannot move this connection to mobile data. */
    private fun wifi(): GitHub? {
        val networks = app.getSystemService(ConnectivityManager::class.java)
        val network = networks.activeNetwork ?: return null
        if (networks.getNetworkCapabilities(network)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) != true) return null
        return GitHub(OkHttpClient.Builder().socketFactory(network.socketFactory).build())
    }

    suspend fun fetch(digest: String, automatic: Boolean): Boolean = withContext(Dispatchers.IO) {
        lock.withLock {
            load()
            val update = release?.takeIf { it.digest == digest } ?: return@withLock true
            if (session >= 0 || automatic && (mode != UpdateMode.Wifi || prefs.getString("blocked", null) == digest)) return@withLock true
            if (prefs.getLong("limit", 0) > clock()) return@withLock true
            val client = if (automatic) wifi() ?: return@withLock false else github
            state.update { it.copy(stage = UpdateStage.Downloading, problem = null) }
            try {
                client.download(update, apk) { bytes ->
                    if (automatic && mode != UpdateMode.Wifi) throw CancellationException()
                    if (bytes == update.size || bytes - state.value.bytes >= 128 * 1024 || bytes < state.value.bytes) state.update { it.copy(bytes = bytes) }
                }
                if (checkFile(update) && automatic && !app.watch.inFront) install(update, true)
                true
            } catch (e: Refused) {
                forget(e.reason)
                true
            } catch (_: Missing) {
                forget(UpdateProblem.Missing)
                true
            } catch (e: RateLimit) {
                prefs.edit { putLong("limit", e.until) }
                show(UpdateProblem.Limit)
                true
            } catch (_: IOException) {
                show(UpdateProblem.Interrupted)
                false
            } finally {
                if (state.value.stage == UpdateStage.Downloading) show(UpdateProblem.Interrupted)
            }
        }
    }

    fun background() {
        if (mode != UpdateMode.Wifi) return
        left = screen?.invoke() ?: left
        val place = left
        app.scope.launch(Dispatchers.IO) {
            if (place != null) graph.keepPlace(place)
            delay(10_000)
            lock.withLock { release?.let { install(it, true) } }
        }
    }

    override fun install() {
        app.scope.launch(Dispatchers.IO) {
            lock.withLock { release?.let { install(it, false) } }
        }
    }

    private suspend fun install(update: Release, automatic: Boolean) {
        if (session >= 0 || state.value.stage !in listOf(UpdateStage.Ready, UpdateStage.Permission)) return
        if (automatic && (mode != UpdateMode.Wifi || app.watch.inFront || app.occupied() || graph.holdsRecording() || prefs.getString("blocked", null) == update.digest)) return
        val place = withContext(Dispatchers.Main) { if (automatic) left else screen?.invoke() } ?: graph.lastPlace()
        if (automatic && place?.writing == true) return
        if (!manager.canRequestPackageInstalls()) return ready()
        if (!app.independent()) return forget()
        state.update { it.copy(stage = UpdateStage.Installing, problem = null) }
        try {
            manager.verify(apk, update, app.packageName)
            val committed = app.stage(update, apk, automatic) { id, opened, sender ->
                if (!graph.drafts.saveBeforeUpdate { it.writingNow() } || place != null && !graph.keepPlace(place)) throw Refused(UpdateProblem.Storage)
                currentCoroutineContext().ensureActive()
                if (!prefs.edit().putInt("session", id).putBoolean("automatic", automatic).commit()) throw Refused(UpdateProblem.Storage)
                withContext(Dispatchers.Main.immediate) {
                    val current = if (automatic) left else screen?.invoke()
                    if (!canCommit(automatic, mode, app.watch.inFront, graph.holdsRecording(), place, current, busy = automatic && app.occupied())) return@withContext false
                    opened.commit(sender)
                    true
                }
            }
            if (!committed) ready()
        } catch (e: Refused) {
            if (e.reason == UpdateProblem.Storage || e.reason == UpdateProblem.Recording) ready(e.reason) else refuse(update, e.reason)
        } catch (e: CancellationException) {
            ready()
            throw e
        } catch (_: Exception) {
            ready(UpdateProblem.Install)
        } finally {
            if (state.value.stage != UpdateStage.Installing) session = -1
        }
    }

    private fun abandon(id: Int) { runCatching { manager.packageInstaller.abandonSession(id) } }

    suspend fun result(intent: Intent) = withContext(Dispatchers.IO) {
        lock.withLock {
            val id = intent.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -1)
            if (id < 0 || id != session || !loaded) return@withLock
            val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
            if (status == PackageInstaller.STATUS_SUCCESS) return@withLock
            if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
                val ask = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java)
                if (!prefs.getBoolean("automatic", false) && ask != null && app.watch.inFront) {
                    state.update { it.copy(confirmation = ask) }
                    return@withLock
                }
                abandon(id)
            }
            session = -1
            prefs.edit { putString("blocked", release?.digest) }
            ready(if (status == PackageInstaller.STATUS_PENDING_USER_ACTION || status == PackageInstaller.STATUS_FAILURE_ABORTED) null else UpdateProblem.Install)
        }
    }

    override fun confirmed(intent: Intent, launched: Boolean) {
        if (state.value.confirmation !== intent) return
        state.update { it.copy(confirmation = null) }
        if (!launched) {
            abandon(session)
            session = -1
            ready(UpdateProblem.Install)
        }
    }

    override fun seen() {
        prefs.edit { putBoolean("updated", false) }
        state.update { it.copy(updated = false) }
    }
}

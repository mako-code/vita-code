package dev.mako.vita.code.update

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentSender
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageInstaller.SessionParams
import android.content.pm.PackageManager
import android.os.Build
import dev.mako.vita.code.settings.UpdateProblem
import dev.mako.vita.code.vita
import java.io.File
import java.io.OutputStream
import java.security.MessageDigest
import okio.ByteString.Companion.toByteString

/** Unknown installers keep control too. An absent installer includes a sideload over USB. */
internal fun independent(app: String, installer: String?, owner: String?, store: Boolean): Boolean =
    (owner == null || owner == app) && !store && (installer == null || installer == app || installer in setOf(
        "com.android.shell", "com.android.packageinstaller", "com.google.android.packageinstaller",
        "com.samsung.android.packageinstaller", "com.miui.packageinstaller",
    ))

internal fun Context.independent(): Boolean = runCatching {
    val source = packageManager.getInstallSourceInfo(packageName)
    val owner = if (Build.VERSION.SDK_INT >= 34) source.updateOwnerPackageName else null
    val store = Build.VERSION.SDK_INT >= 33 && source.packageSource == PackageInstaller.PACKAGE_SOURCE_STORE
    independent(packageName, source.installingPackageName, owner, store)
}.getOrDefault(false)

internal data class Identity(val name: String, val code: Long, val version: String?, val signers: Set<String>)

private fun PackageInfo.identity() = Identity(packageName, longVersionCode, versionName,
    signingInfo?.apkContentsSigners.orEmpty().mapTo(HashSet()) { it.toCharsString() })

internal fun verifyIdentity(installed: Identity, archive: Identity, version: String) {
    if (archive.name != installed.name) throw Refused(UpdateProblem.Package)
    if (archive.code <= installed.code || archive.version != version) throw Refused(UpdateProblem.Version)
    // The complete current signer set, never just one match or any certificate from the signing history.
    if (installed.signers.isEmpty() || archive.signers != installed.signers) throw Refused(UpdateProblem.Signer)
}

/** The second pass covers the bytes actually written to the session. A changed file cannot be committed. */
internal fun Release.verifyBytes(file: File, out: OutputStream? = null) {
    if (size !in 1..MaxApk || file.length() != size) throw Refused(UpdateProblem.Size)
    val hash = MessageDigest.getInstance("SHA-256")
    var written = 0L
    file.inputStream().use { input ->
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            written += read
            if (written > size) throw Refused(UpdateProblem.Size)
            hash.update(buffer, 0, read)
            out?.write(buffer, 0, read)
        }
    }
    if (written != size) throw Refused(UpdateProblem.Size)
    if ("sha256:" + hash.digest().toByteString().hex() != digest) throw Refused(UpdateProblem.Checksum)
}

internal fun PackageManager.verify(file: File, release: Release, app: String) = try {
    release.verifyBytes(file)
    val installed = getPackageInfo(app, PackageManager.GET_SIGNING_CERTIFICATES)
    val archive = getPackageArchiveInfo(file.absolutePath, PackageManager.GET_SIGNING_CERTIFICATES)
        ?: throw Refused(UpdateProblem.Asset)
    verifyIdentity(installed.identity(), archive.identity(), release.version)
} catch (e: Refused) {
    throw e
} catch (_: Exception) {
    // A vanished file or an archive Android cannot parse must not escape the worker at startup.
    throw Refused(UpdateProblem.Asset)
}

/** Open only after verification. Abandon even if writing the first byte, saving a draft or committing fails. */
internal suspend fun Context.stage(
    release: Release, file: File, automatic: Boolean, commit: suspend (Int, PackageInstaller.Session, IntentSender) -> Boolean,
): Boolean {
    val installer = packageManager.packageInstaller
    val params = SessionParams(SessionParams.MODE_FULL_INSTALL).apply {
        setAppPackageName(packageName)
        setSize(release.size)
        setRequireUserAction(if (automatic) SessionParams.USER_ACTION_NOT_REQUIRED else SessionParams.USER_ACTION_REQUIRED)
    }
    val id = installer.createSession(params)
    var submitted = false
    try {
        installer.openSession(id).use { session ->
            session.openWrite("base.apk", 0, release.size).use {
                release.verifyBytes(file, it)
                session.fsync(it)
            }
            // PackageInstaller supplies the status and confirmation intent. Only this explicit, private receiver gets them.
            val result = PendingIntent.getBroadcast(this, id, Intent(this, InstallResult::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE)
            submitted = commit(id, session, result.intentSender)
            return submitted
        }
    } finally {
        if (!submitted) runCatching { installer.abandonSession(id) }
    }
}

class InstallResult : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val updates = context.vita.updates ?: return
        val pending = goAsync()
        context.vita.launchQuietly(pending::finish) { updates.result(intent) }
    }
}

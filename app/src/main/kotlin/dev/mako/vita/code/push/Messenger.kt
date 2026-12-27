package dev.mako.vita.code.push

import android.content.Context
import android.os.SystemClock
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailabilityLight
import com.google.android.gms.tasks.Task
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.installations.FirebaseInstallations
import com.google.firebase.installations.FirebaseInstallationsException
import com.google.firebase.messaging.FirebaseMessaging
import kotlin.coroutines.resume
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull

/** The service that wakes the phone, for whichever project the relay sends in. Its answer to [register] comes to [Push.registered]. */
interface Messenger {
    /** Whether this phone can take part at all. */
    val here: Boolean

    fun register(project: FirebaseProject)

    /** A failed or stalled attempt can be retried at the next ordinary renewal. */
    val registrationFailed: Boolean

    /** While the relay page is visible, report a rejection or an expired attempt as it happens. */
    val failures: Flow<Boolean>

    /** This SDK cannot re-open a retired project until the process starts again. */
    val needsRestart: Boolean get() = false

    /** Whether [name] is what this phone is called in [project] now, and not an answer that comes late from another one. */
    suspend fun isCalled(name: String, project: FirebaseProject): Boolean

    /**
     * Gives this phone's name in [project] up for good, so that whatever was sealed for it leads nowhere. The next
     * [register] brings another one. False when Google could not be asked.
     */
    suspend fun forget(project: FirebaseProject): Boolean

    /** Throws away what is on this phone of names nobody can ask Google to delete any more, so that none ever comes back. */
    fun clearOld()
}

/**
 * Firebase Messaging, and nothing else of Firebase. It does not start with the app: no word goes to Google before the
 * user turns pushes on, and turning them off takes this phone's name there back. Only one project is open at a time,
 * always as the default one, since Firebase tells of a new name for no other.
 */
class FirebaseMessenger(private val context: Context) : Messenger {
    override val here: Boolean by lazy { GoogleApiAvailabilityLight.getInstance().isGooglePlayServicesAvailable(context) == ConnectionResult.SUCCESS }

    private val FirebaseProject.options get() = FirebaseOptions.Builder()
        .setApplicationId(app).setApiKey(key).setProjectId(project).setGcmSenderId(sender).build()

    @Synchronized
    private fun open(project: FirebaseProject): FirebaseMessaging {
        val options = project.options
        if (FirebaseApp.getApps(context).firstOrNull()?.options != options) {
            close()
            FirebaseApp.initializeApp(context, options)
        }
        return FirebaseMessaging.getInstance()
    }

    // On a cold start an existing installation must survive. After a relay change the
    // new project must start fresh, or the SDK attempts the legacy Instance ID migration
    // a second time and opens two DataStores on the same preferences file.
    private var needsFreshName = false
    private var preparing: Task<Void>? = null
    private val closed = HashSet<String>()
    @Volatile private var deferred: FirebaseProject? = null
    override val needsRestart get() = deferred != null

    // firebase-common 23.0.0 keeps each app ID's heartbeat DataStore open even after
    // FirebaseApp.delete(). Reopening it stalls Messaging's legacy RPC. Prefer the
    // direct connection until the next process start or a Play services update.
    private fun wouldReopen(project: FirebaseProject): Boolean {
        val current = FirebaseApp.getApps(context).firstOrNull()?.options
        if (current == project.options) return false
        if (current?.applicationId != project.app && project.app !in closed) return false
        return GoogleApiAvailabilityLight.getInstance().isGooglePlayServicesAvailable(context, RegistrationV1) != ConnectionResult.SUCCESS
    }

    @Synchronized
    private fun close() {
        FirebaseApp.getApps(context).forEach {
            closed += it.options.applicationId
            it.delete()
            retired()
        }
    }

    @Synchronized
    private fun retired() {
        deferred = null
        needsFreshName = true
        preparing = null
        registering.value = null
    }

    // Some SDK failures leave a task without a completion callback. One such failure
    // must not prevent every later attempt to register or turn notifications off.
    private class Registration(val task: Task<*>) {
        private val due = SystemClock.elapsedRealtime() + RegistrationMs
        val remaining get() = due - SystemClock.elapsedRealtime()
        val pending get() = !task.isComplete && remaining > 0
        // A task can outlive many visits to Settings. Install only one listener on it.
        val finished = CompletableDeferred<Unit>()
        init { task.addOnCompleteListener(Runnable::run) { finished.complete(Unit) } }
    }

    private val registering = MutableStateFlow<Registration?>(null)

    override val registrationFailed: Boolean
        get() = needsRestart || registering.value?.let { !it.pending && !it.task.isSuccessful } == true

    @OptIn(ExperimentalCoroutinesApi::class)
    override val failures: Flow<Boolean> = registering.transformLatest { attempt ->
        if (attempt?.pending == true) {
            emit(false)
            withTimeoutOrNull(attempt.remaining) { attempt.finished.await() }
        }
        emit(attempt != null && !attempt.task.isSuccessful)
    }

    @Synchronized
    override fun register(project: FirebaseProject) {
        deferred = project.takeIf(::wouldReopen)
        if (needsRestart) return
        val messaging = open(project)
        if (registering.value?.pending == true) return
        if (needsFreshName && preparing?.isSuccessful != true) preparing = FirebaseInstallations.getInstance().delete()
        registering.value = Registration(preparing?.onSuccessTask(Runnable::run) { messaging.register() } ?: messaging.register())
    }

    override suspend fun isCalled(name: String, project: FirebaseProject): Boolean {
        // A callback can belong to a previous relay. It must never choose the active
        // project, especially before register() has checked whether it can be reopened.
        if (deferred == project || FirebaseApp.getApps(context).firstOrNull()?.options != project.options) return false
        return withTimeoutOrNull(ForgetMs) {
            if (needsFreshName && preparing?.ended()?.isSuccessful != true) return@withTimeoutOrNull false
            FirebaseInstallations.getInstance().id.ended().let { it.isSuccessful && it.result == name }
        } == true
    }

    /** Only to unregister would bring the same name back the next time, and with it every address that was ever given out. */
    override suspend fun forget(project: FirebaseProject): Boolean {
        // No name was requested on this attempt. The previous registration had
        // already been withdrawn before the user chose this project again.
        if (deferred == project) {
            retired()
            return true
        }
        val forgotten = withTimeoutOrNull(ForgetMs) {
            registering.value?.takeIf { it.pending }?.task?.ended()
            val messaging = open(project)
            val names = FirebaseInstallations.getInstance()
            if (messaging.unregister().ended().isSuccessful) names.delete().ended().let { it.isSuccessful || it.isRefused } else names.getToken(true).ended().isRefused
        } == true
        // Keep the unregistered SDK instance while this process lives. Recreating it for
        // the same app opens its heartbeat DataStore twice. Auto-init stays disabled.
        if (forgotten) retired()
        return forgotten
    }

    /** The files of Firebase's own library. It finds a name there by its project, also one from before an update. */
    @Synchronized
    override fun clearOld() {
        close()
        retired()
        context.noBackupFilesDir.listFiles { file -> file.name.startsWith("PersistedInstallation.") }?.forEach { it.delete() }
        context.deleteSharedPreferences("com.google.android.gms.appid")
    }

    /**
     * The project is gone, or takes its key no more, so nobody can ever take the name back there. That must not hold up
     * the next relay. What was sealed for the name ends within [AddressLivesMs].
     */
    private val Task<*>.isRefused: Boolean get() = (exception as? FirebaseInstallationsException)?.status == FirebaseInstallationsException.Status.BAD_CONFIG

    private suspend fun <T> Task<T>.ended(): Task<T> = suspendCancellableCoroutine { waiting -> addOnCompleteListener(Runnable::run) { waiting.resume(it) } }

    private companion object {
        const val ForgetMs = 8_000L
        const val RegistrationMs = 120_000L
        // GmsRegistrationClient in firebase-messaging 26.0.3, with installation IDs enabled.
        const val RegistrationV1 = 261_200_000
    }
}

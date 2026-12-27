package dev.mako.vita.code.push

import android.content.Context
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailabilityLight
import com.google.android.gms.tasks.Task
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.installations.FirebaseInstallations
import com.google.firebase.installations.FirebaseInstallationsException
import com.google.firebase.messaging.FirebaseMessaging
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull

/** The service that wakes the phone, for whichever project the relay sends in. Its answer to [register] comes to [Push.registered]. */
interface Messenger {
    /** Whether this phone can take part at all. */
    val here: Boolean

    fun register(project: FirebaseProject)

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

    @Synchronized
    private fun open(project: FirebaseProject): FirebaseMessaging {
        val options = FirebaseOptions.Builder().setApplicationId(project.app).setApiKey(project.key).setProjectId(project.project).setGcmSenderId(project.sender).build()
        if (FirebaseApp.getApps(context).firstOrNull()?.options != options) {
            close()
            FirebaseApp.initializeApp(context, options)
        }
        return FirebaseMessaging.getInstance()
    }

    @Synchronized
    private fun close() = FirebaseApp.getApps(context).forEach { it.delete() }

    /** Firebase must not be closed while it still works on this. */
    @Volatile private var registering: Task<*>? = null

    override fun register(project: FirebaseProject) {
        registering = open(project).register()
    }

    override suspend fun isCalled(name: String, project: FirebaseProject): Boolean {
        open(project)
        return withTimeoutOrNull(ForgetMs) { FirebaseInstallations.getInstance().id.ended().let { it.isSuccessful && it.result == name } } == true
    }

    /** Only to unregister would bring the same name back the next time, and with it every address that was ever given out. */
    override suspend fun forget(project: FirebaseProject): Boolean {
        val forgotten = withTimeoutOrNull(ForgetMs) {
            registering?.ended()
            val messaging = open(project)
            val names = FirebaseInstallations.getInstance()
            if (messaging.unregister().ended().isSuccessful) names.delete().ended().let { it.isSuccessful || it.isRefused } else names.getToken(true).ended().isRefused
        } == true
        if (forgotten) close()
        return forgotten
    }

    /** The files of Firebase's own library. It finds a name there by its project, also one from before an update. */
    @Synchronized
    override fun clearOld() {
        close()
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
    }
}

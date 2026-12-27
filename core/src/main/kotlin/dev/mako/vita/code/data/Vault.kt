package dev.mako.vita.code.data

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import android.util.Log
import java.io.File
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.ProviderException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.KSerializer
import dev.mako.vita.protocol.WireJson

/** What the vault has under a name. Only [Some] and [None] say what is saved. */
sealed interface Kept<out T> {
    /** There is no such file. */
    data object None : Kept<Nothing>

    data class Some<T>(val value: T) : Kept<T>

    /** There is a file and it cannot be read now. It stays as it is, nothing is written over it, and it is tried again. */
    data class Unread(val cause: Throwable) : Kept<Nothing>

    /** It will not be read again: Android gave up the key, or the file is damaged. It was put aside, not deleted. */
    data class Lost(val cause: Throwable) : Kept<Nothing>
}

/** What stands between the phone and what it saved, by the names of the files. */
data class VaultTrouble(
    /** There and not readable now, or not to be sealed now: the key store does not answer. */
    val waiting: Set<String> = emptySet(),
    /** Put aside for good and not said yet, see [Vault.tell]. */
    val lost: Set<String> = emptySet(),
    /** The phone took no write, as when it is full. What was to be saved is kept and tried again. */
    val unsaved: Set<String> = emptySet(),
) {
    /** Whether the user's computers or their account are among [names]. */
    fun signIns(names: Set<String>): Boolean = names.any { it == "environments" || it == "connect" }
}

enum class VaultNews { Waiting, Lost, Unsaved }

/** A file that is there has not been read, so nobody knows what a write would take away. */
class NotReadYet(name: String, cause: Throwable) : IOException("$name cannot be read now and is not written over", cause)

/**
 * Small files encrypted with a key that never leaves the Android Keystore.
 *
 * A file that cannot be read is not an empty one: [look] tells the two apart, and [write] refuses to go over a file
 * that this run of the app could not read. [await] and [save] try again by themselves, after [pauses], and at once
 * with [retry].
 */
class Vault(
    private val directory: File,
    private val scope: CoroutineScope? = null,
    /** How long to wait before the next try, or null to wait for [retry]. */
    private val pauses: (attempt: Int) -> Long? = Vault::pause,
) {
    init {
        directory.mkdirs()
    }

    private val key: SecretKey by lazy {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        store.getKey(Alias, null) as? SecretKey ?: KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(
                KeyGenParameterSpec.Builder(Alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .build(),
            )
            generateKey()
        }
    }

    /** One write at a time, so that a try of [save] never crosses a write of the same file. */
    private val writing = Any()

    /** Files this run has read or written, which may be written again. */
    private val known = ConcurrentHashMap.newKeySet<String>()
    /** Files that are there and were not readable at the last look, with the reason. */
    private val waiting = ConcurrentHashMap<String, Throwable>()
    private val lostMark = File(directory, LostMark)
    private val lost = ConcurrentHashMap.newKeySet<String>().apply { runCatching { addAll(lostMark.readLines().filter { it.isNotBlank() }) } }

    /** What could not be written, by name, and how to write it. [full] is false where the key store was the reason. */
    private class Owed(val full: Boolean, val write: () -> Unit)
    private val owed = ConcurrentHashMap<String, Owed>()
    private val retrying = AtomicBoolean()
    private val nudges = MutableStateFlow(0)
    private val told = HashSet<VaultNews>()

    private val _trouble = MutableStateFlow(VaultTrouble(lost = HashSet(lost)))
    val trouble: StateFlow<VaultTrouble> = _trouble.asStateFlow()

    private fun file(name: String) = File(directory, name)

    /**
     * Says what is so now. One at a time, so that the last word is the newest. The sets are copied by their iterators:
     * `toSet` asks for the size first, and another thread may have emptied them by the time it takes the one element.
     */
    private fun refresh() = synchronized(told) {
        val unwritten = HashMap(owed)
        val next = VaultTrouble(HashSet(waiting.keys) + unwritten.filterValues { !it.full }.keys, HashSet(lost), unwritten.filterValues { it.full }.keys)
        if (next.waiting.isEmpty()) told -= VaultNews.Waiting
        if (next.unsaved.isEmpty()) told -= VaultNews.Unsaved
        _trouble.value = next
    }

    /** True the first time it is asked while there is [news], so that each trouble is said once. What was lost is then never said again. */
    fun tell(news: VaultNews): Boolean = synchronized(told) {
        val now = _trouble.value
        when (news) {
            VaultNews.Waiting -> now.waiting.isNotEmpty() && told.add(news)
            VaultNews.Unsaved -> now.unsaved.isNotEmpty() && told.add(news)
            VaultNews.Lost -> now.lost.isNotEmpty().also {
                if (it) {
                    lostMark.delete()
                    lost.clear()
                    refresh()
                }
            }
        }
    }

    /** The plain text of a file, or why there is none. */
    private fun open(name: String): Kept<String> {
        val file = file(name)
        if (!file.exists()) return Kept.None
        val bytes = try {
            AtomicFile(file).keptBytes()
        } catch (error: IOException) {
            return if (file.exists()) unread(name, error) else Kept.None
        }
        val plain = try {
            if (bytes.size < IvBytes + TagBytes) throw AEADBadTagException("$name is too short to be whole")
            val cipher = Cipher.getInstance(Transformation)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TagBytes * 8, bytes, 0, IvBytes))
            String(cipher.doFinal(bytes, IvBytes, bytes.size - IvBytes))
        } catch (error: Exception) {
            // Only what can never get better counts as gone. Everything else the key store may answer differently next time.
            val forGood = generateSequence<Throwable>(error) { it.cause }.any { it is AEADBadTagException || it is KeyPermanentlyInvalidatedException }
            return if (forGood) putAside(name, error) else unread(name, error)
        }
        known += name
        if (waiting.remove(name) != null) refresh()
        return Kept.Some(plain)
    }

    private fun unread(name: String, error: Throwable): Kept.Unread {
        Log.w("Vita", "$name cannot be read now", error)
        if (waiting.put(name, error) == null) refresh()
        return Kept.Unread(error)
    }

    /** Takes a file that will not be read again out of the way, under a name that says when. It is said once, see [tell]. */
    private fun putAside(name: String, error: Throwable): Kept<Nothing> {
        Log.w("Vita", "$name will not be read again and is put aside", error)
        if (!file(name).renameTo(file("$name$Aside${System.currentTimeMillis()}"))) return unread(name, error)
        waiting.remove(name)
        lost += name
        runCatching { lostMark.writeText(HashSet(lost).joinToString("\n")) }
        refresh()
        return Kept.Lost(error)
    }

    fun <T> look(name: String, serializer: KSerializer<T>): Kept<T> = when (val plain = open(name)) {
        is Kept.Some -> try {
            Kept.Some(WireJson.decodeFromString(serializer, plain.value))
        } catch (error: IllegalArgumentException) {
            // It was unsealed and is not what this app writes. No later try reads it differently.
            known -= name
            putAside(name, error)
        }
        Kept.None -> Kept.None
        is Kept.Unread -> plain
        is Kept.Lost -> plain
    }

    /** What is saved, or null when there is nothing or it cannot be read. Whoever must tell these apart uses [look]. */
    fun <T> read(name: String, serializer: KSerializer<T>): T? = (look(name, serializer) as? Kept.Some)?.value

    /** Looks until [name] can be read or is known to be gone. Never [Kept.Unread]. */
    suspend fun <T> await(name: String, serializer: KSerializer<T>): Kept<T> {
        var attempt = 0
        while (true) {
            val seen = nudges.value
            val kept = look(name, serializer)
            if (kept !is Kept.Unread) return kept
            rest(attempt++, seen)
        }
    }

    private suspend fun rest(attempt: Int, seen: Int) {
        val pause = pauses(attempt)
        if (pause == null) nudges.first { it != seen } else withTimeoutOrNull(pause) { nudges.first { it != seen } }
    }

    /** Tries now whatever waits to be read or written: the app came forward, or the user asked. */
    fun retry() = nudges.update { it + 1 }

    /**
     * Writes [value]. With [over] also where the file that is there could not be read, which is for the user's own
     * decision to begin anew.
     */
    fun <T> write(name: String, serializer: KSerializer<T>, value: T, over: Boolean = false) = put(name, serializer, over) { value }

    private fun <T> put(name: String, serializer: KSerializer<T>, over: Boolean = false, value: () -> T) = synchronized(writing) {
        if (!over) {
            // Whoever looked last could not read it, and has gone on without what is in it. That the key store answers again by now changes nothing about that.
            waiting[name]?.let { throw NotReadYet(name, it) }
            if (name !in known) (open(name) as? Kept.Unread)?.let { throw NotReadYet(name, it.cause) }
        }
        val cipher = Cipher.getInstance(Transformation).apply { init(Cipher.ENCRYPT_MODE, key) }
        val sealed = cipher.iv + cipher.doFinal(WireJson.encodeToString(serializer, value()).toByteArray())
        val file = AtomicFile(file(name))
        val stream = file.startWrite()
        try {
            stream.write(sealed)
            file.finishWrite(stream)
        } catch (error: Throwable) {
            file.failWrite(stream)
            throw error
        }
        known += name
        if (waiting.remove(name) != null) refresh()
    }

    /**
     * Writes what [value] gives at that moment, and never throws for a phone that is full or a key store that does not
     * answer: what was to be saved stays with whoever has it, and is asked for again at each later try until it is
     * written. False when it is not written yet.
     */
    fun <T> save(name: String, serializer: KSerializer<T>, value: () -> T): Boolean {
        val write = { put(name, serializer, value = value) }
        val failed = attempt(write)
        if (failed == null) {
            if (owed.remove(name) != null) refresh()
            return true
        }
        owed[name] = failed
        refresh()
        retryLater()
        return false
    }

    /** Null when it is written. Only what a later try can mend is held back, anything else is a mistake in the app. */
    private fun attempt(write: () -> Unit): Owed? = try {
        write()
        null
    } catch (error: IOException) {
        Log.w("Vita", "Not saved yet", error)
        Owed(full = error !is NotReadYet, write)
    } catch (error: GeneralSecurityException) {
        Log.w("Vita", "Not sealed yet", error)
        Owed(full = false, write)
    } catch (error: ProviderException) {
        Log.w("Vita", "Not sealed yet", error)
        Owed(full = false, write)
    }

    private fun retryLater() {
        val scope = scope ?: return
        if (!retrying.compareAndSet(false, true)) return
        scope.launch(Dispatchers.IO) {
            try {
                var attempt = 0
                while (owed.isNotEmpty()) {
                    rest(attempt++, nudges.value)
                    for ((name, old) in HashMap(owed)) {
                        val failed = attempt(old.write)
                        // A newer one that came meanwhile stays.
                        if (failed == null) owed.remove(name, old) else owed.replace(name, old, failed)
                    }
                    refresh()
                }
            } finally {
                retrying.set(false)
            }
            if (owed.isNotEmpty()) retryLater()
        }
    }

    fun exists(name: String): Boolean = file(name).exists()

    fun delete(name: String) {
        synchronized(writing) { AtomicFile(file(name)).delete() }
        owed.remove(name)
        waiting.remove(name)
        refresh()
    }

    /**
     * Takes away everything that was put aside, and [also] these. For when something that may be in them is to be
     * forgotten: nobody can read them to see.
     */
    fun deleteOld(vararg also: String) {
        directory.listFiles { file -> Aside in file.name || file.name in also }?.forEach { it.delete() }
    }

    companion object {
        private const val Alias = "vita.vault"
        private const val Transformation = "AES/GCM/NoPadding"
        private const val IvBytes = 12
        private const val TagBytes = 16
        private const val Aside = ".aside."
        private const val LostMark = ".lost"

        /** After 1, 2, 4, 8, 16 and 32 seconds, then every minute until ten minutes have passed. After that only [retry] tries. */
        fun pause(attempt: Int): Long? = if (attempt >= 15) null else minOf(60_000L, 1_000L shl attempt)
    }
}

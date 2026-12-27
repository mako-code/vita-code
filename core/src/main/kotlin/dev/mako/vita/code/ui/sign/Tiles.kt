package dev.mako.vita.code.ui.sign

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.toArgb
import dev.mako.vita.code.data.AssetRef
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.Graph
import dev.mako.vita.code.data.Prefs
import dev.mako.vita.code.data.pref
import dev.mako.vita.code.ui.theme.Day
import dev.mako.vita.code.ui.theme.Night
import dev.mako.vita.code.ui.theme.WaveSet
import dev.mako.vita.protocol.ProjectIcon
import dev.mako.vita.protocol.ProjectShell
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** What stands in front of a thread. Where there is only a project, the last three show its sign. */
@Serializable
enum class TileShow(/** Belongs to the project, and not to what its thread does. */ val ofProject: Boolean) {
    @SerialName("sign-progress") SignProgress(true),
    @SerialName("sign") Sign(true),
    @SerialName("state") State(false),
    @SerialName("agent") Agent(false),
    @SerialName("emoji") Emoji(true),
    @SerialName("letter") Letter(true),
    @SerialName("nothing") Nothing(false),
}

/** What somebody chose for one project. */
@Serializable
enum class SignKind {
    @SerialName("wave") Wave,
    @SerialName("emoji") Emoji,
    @SerialName("letter") Letter,
    @SerialName("picture") Picture,
}

/** The sign of one project on this phone. What it does not say follows from the name. */
@Serializable
data class SignChoice(val kind: SignKind, val set: WaveSet? = null, val shape: Int = 0, val emoji: String? = null, val letters: String? = null)

object TilePrefs {
    val show = pref("tileShow", TileShow.SignProgress)
    val pictures = pref("tilePictures", true)

    /** By [TileProject.key]. */
    val choices = pref("projectSigns", emptyMap<String, SignChoice>())

    /** The colors every name was given on this phone. */
    internal val sets = pref("signSets", emptyMap<String, WaveSet>())

    /** By [TileProject.key]. */
    internal val notes = pref("tileGrounds", emptyMap<String, PictureNote>())
}

/** What a tile has to know about a project. */
@Immutable
data class TileProject(val key: String, val title: String, /** Set in T3. */ val own: ProjectIcon?, /** The file its computer finds in the folder. */ val picture: AssetRef?)

/** Null for the project that holds threads without one. */
fun ProjectShell.tile(environmentId: String): TileProject? =
    if (isScratch) null else TileProject("$environmentId/$id", title, projectIcon, AssetRef.projectIcon(environmentId, workspaceRoot, faviconPath))

/** What is seen of a project. */
@Immutable
sealed interface Face {
    data class Wave(val sign: Sign) : Face

    /** An emoji, or a letter or two. */
    data class Glyph(val text: String) : Face

    /** [ref] once it is there, and [until] then, or if there is none, a wave. */
    data class Picture(val ref: AssetRef, val until: Wave, val key: String) : Face
}

/** The first letter of a name, or a dot for one without any. */
internal fun initial(title: String): String = title.firstOrNull { it.isLetterOrDigit() }?.uppercase() ?: "·"

/** The settings of all tiles at one moment. */
@Immutable
data class TileLook(val show: TileShow = TileShow.SignProgress, val pictures: Boolean = true, val choices: Map<String, SignChoice> = emptyMap()) {
    /** The stream of a [project], whatever stands in the middle of its window. */
    fun sign(project: TileProject, set: (String) -> WaveSet): Sign = choices[project.key].let { Sign(it?.set ?: set(project.title), signSeed(project.title, it?.shape ?: 0)) }

    /** Which of all the things that could stand for a [project] does. [set] gives the colors of a name. */
    fun face(project: TileProject, set: (String) -> WaveSet): Face {
        val choice = choices[project.key]
        fun wave() = Face.Wave(sign(project, set))
        fun picture() = project.picture?.let { Face.Picture(it, wave(), project.key) }
        val own = project.own?.let { it.emoji ?: it.text }
        // What was chosen for this one project counts more than what holds for all of them.
        return when (choice?.kind) {
            SignKind.Wave -> wave()
            SignKind.Emoji -> Face.Glyph(choice.emoji ?: project.own?.emoji ?: emojiOf(project.title, set(project.title)))
            SignKind.Letter -> Face.Glyph(choice.letters ?: project.own?.text ?: initial(project.title))
            SignKind.Picture -> picture() ?: wave()
            null -> when (show) {
                TileShow.Emoji -> Face.Glyph(project.own?.emoji ?: emojiOf(project.title, set(project.title)))
                TileShow.Letter -> Face.Glyph(project.own?.text ?: initial(project.title))
                else -> own?.let(Face::Glyph) ?: picture().takeIf { pictures } ?: wave()
            }
        }
    }
}

private const val MostNotes = 500
private const val MostHeld = 48

/** The tiles of the app: how they are set, and what this phone remembers about each project. */
@Stable
class Tiles(private val prefs: Prefs, scope: CoroutineScope, /** The names of all projects there are now. */ private val names: () -> Set<String>) {
    /** Changes only with a setting, so a row that reads it is not composed again while a list scrolls. */
    var look by mutableStateOf(TileLook(prefs[TilePrefs.show], prefs[TilePrefs.pictures], prefs[TilePrefs.choices]))
        private set

    private val sets = ConcurrentHashMap(prefs[TilePrefs.sets])

    init {
        combine(prefs.flow(TilePrefs.show), prefs.flow(TilePrefs.pictures), prefs.flow(TilePrefs.choices), ::TileLook).onEach { look = it }.launchIn(scope)
    }

    fun face(project: TileProject, show: TileShow = look.show): Face = (if (show == look.show) look else look.copy(show = show)).face(project, ::setOf)

    fun sign(project: TileProject): Sign = look.sign(project, ::setOf)

    /** The colors of a [name]. The first time they are given out so that no other project on this phone looks the same, and then they stay. */
    fun setOf(name: String): WaveSet = sets[name] ?: synchronized(sets) {
        sets[name] ?: run {
            // Names that are gone give theirs back once there are no others left.
            if (sets.values.toSet().size >= SignSets.size) names().let { now -> if (now.isNotEmpty()) sets.keys.retainAll(now) }
            freeSet(name, sets.values + look.choices.values.mapNotNull { it.set }).also {
                sets[name] = it
                prefs[TilePrefs.sets] = HashMap(sets)
            }
        }
    }

    /**
     * The window of a [project] as a still picture [px] wide, for a notification or a widget, with the sign of the [agent]
     * who works there if the lists show that. A picture from the project's folder lies behind a link that may have run out
     * by then, so its stream stands there unless this phone has [kept] the file. Without a project it is the gray one of
     * the thread with this [key].
     */
    fun still(context: Context, project: TileProject?, key: String, agent: String?, px: Int, dark: Boolean, kept: KeptPicture? = null): Bitmap {
        val glyph = (project?.let(::face) as? Face.Glyph)?.text
        val mark = AgentSign.of(agent).takeIf { look.show == TileShow.Agent }
        val colors = if (dark) Night else Day
        val sign = project?.let(::sign)
        val picture = kept.takeIf { mark == null && glyph == null }
        val window = WindowArt.bitmap(context, WindowLook(sign?.set, sign?.seed ?: courseOf(key), glyph != null || mark != null || picture != null, px, Strands, dark, colors.ink, colors.rose), Going.Shown)
        val canvas = Canvas(window)
        if (mark != null) canvas.icon(mark.path, px, (mark.color(dark) ?: colors.ink).toArgb())
        else if (glyph != null) canvas.glyph(glyph, px, colors.ink.toArgb())
        else picture?.draw(canvas, px, dark)
        return window
    }

    fun choose(projects: Collection<TileProject>, choice: SignChoice?) {
        val keys = projects.map { it.key }
        prefs[TilePrefs.choices] = prefs[TilePrefs.choices].let { all -> if (choice == null) all - keys.toSet() else all + keys.associateWith { choice } }
    }

    /** One for each project with a picture. */
    private val notes = ConcurrentHashMap(prefs[TilePrefs.notes])

    internal fun note(key: String): PictureNote? = notes[key]

    /** The pictures themselves, for as long as the app runs. The first ones are read before a page asks for them. */
    private val held = mutableStateMapOf<String, KeptPicture>()

    internal fun held(key: String, host: EnvironmentConnection?): KeptPicture? =
        held[key]?.takeIf { it.note == notes[key] && it.note.belongsTo(host) }

    /** Reads the picture of each [project] that the phone still has, so that its tile is whole at once. */
    suspend fun warm(graph: Graph, projects: Collection<TileProject>) = coroutineScope {
        projects.distinctBy { it.key }.filter { it.key !in held }.take(MostHeld).map { async { graph.keptPicture(it)?.let { picture -> hold(it.key, picture) } } }.awaitAll()
        Unit
    }

    internal fun hold(key: String, picture: KeptPicture) {
        while (held.size >= MostHeld) held.remove(held.keys.first())
        held[key] = picture
    }

    internal fun keep(key: String, note: PictureNote) {
        while (notes.size >= MostNotes) notes.remove(notes.keys.first())
        notes[key] = note
        prefs[TilePrefs.notes] = HashMap(notes)
    }
}

/** Older installations used the unprefixed revision until that computer was removed. */
internal fun PictureNote.belongsTo(host: EnvironmentConnection?): Boolean {
    val tag = host?.saved?.mediaKey.orEmpty()
    return tag.isEmpty() || revision.startsWith("$tag/")
}

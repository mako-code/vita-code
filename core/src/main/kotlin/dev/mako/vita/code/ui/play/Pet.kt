package dev.mako.vita.code.ui.play

import dev.mako.vita.code.core.R
import dev.mako.vita.code.data.pref
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Who can sit on the message box. [left], [right] and [high] are the room each needs around its seat in dp, with all it
 * does there. One that [turns] looks at the words from the other side too; the others have signs that would be mirrored.
 */
@Serializable
enum class Pet(internal val drawing: Drawing, val title: String, val about: Int, val left: Float, val right: Float, val high: Float, /** Its height while it neither stands up nor jumps. */ val calm: Float, val turns: Boolean = false) {
    @SerialName("nook") Nook(NookDrawing, "Nook", R.string.play_nook_about, 58f, 58f, 36f, 22f),
    @SerialName("kelp") Kelp(KelpDrawing, "Kelp", R.string.play_kelp_about, 36f, 36f, 44f, 25f, true),
    @SerialName("lume") Lume(LumeDrawing, "Lume", R.string.play_lume_about, 22f, 22f, 40f, 31f),
    @SerialName("tod") Tod(TodDrawing, "Tod", R.string.play_tod_about, 20f, 54f, 42f, 33f, true),
    @SerialName("hush") Hush(HushDrawing, "Hush", R.string.play_hush_about, 27f, 27f, 44f, 36f),
    @SerialName("soot") Soot(SootDrawing, "Soot", R.string.play_soot_about, 28f, 26f, 42f, 37f, true),
    @SerialName("husk") Husk(HuskDrawing, "Husk", R.string.play_husk_about, 30f, 26f, 32f, 25f),
    @SerialName("glim") Glim(GlimDrawing, "Glim", R.string.play_glim_about, 34f, 36f, 30f, 21f, true),
    @SerialName("burr") Burr(BurrDrawing, "Burr", R.string.play_burr_about, 32f, 34f, 34f, 25f, true),
    @SerialName("dunlin") Dunlin(DunlinDrawing, "Dunlin", R.string.play_dunlin_about, 44f, 43f, 42f, 31f, true),
    @SerialName("bluff") Bluff(BluffDrawing, "Bluff", R.string.play_bluff_about, 32f, 36f, 40f, 22f, true),
    @SerialName("plume") Plume(PlumeDrawing, "Plume", R.string.play_plume_about, 18f, 18f, 44f, 40f),
    @SerialName("cirrus") Cirrus(CirrusDrawing, "Cirrus", R.string.play_cirrus_about, 26f, 26f, 44f, 37f),
    @SerialName("skiff") Skiff(SkiffDrawing, "Skiff", R.string.play_skiff_about, 28f, 26f, 42f, 36f),
    @SerialName("skerry") Skerry(SkerryDrawing, "Skerry", R.string.play_skerry_about, 32f, 32f, 44f, 40f),
    @SerialName("wick") Wick(WickDrawing, "Wick", R.string.play_wick_about, 24f, 24f, 42f, 35f),
    @SerialName("simmer") Simmer(SimmerDrawing, "Simmer", R.string.play_simmer_about, 42f, 24f, 40f, 36f, true),
    @SerialName("cog") Cog(CogDrawing, "Cog", R.string.play_cog_about, 30f, 32f, 38f, 30f, true),
    @SerialName("fold") Fold(FoldDrawing, "Fold", R.string.play_fold_about, 18f, 24f, 46f, 37f, true),
    @SerialName("crease") Crease(CreaseDrawing, "Crease", R.string.play_crease_about, 33f, 25f, 42f, 29f, true),
    @SerialName("sprig") Sprig(SprigDrawing, "Sprig", R.string.play_sprig_about, 22f, 20f, 42f, 39f),
}

@Serializable
enum class Celebrations {
    @SerialName("off") Off,
    @SerialName("subtle") Subtle,
    @SerialName("full") Full,
}

/** All of it is off until somebody turns it on. */
object PlayPrefs {
    val pet = pref<Pet?>("playPet", null)
    val celebrations = pref("playCelebrations", Celebrations.Off)

    /** The pet holds up the project of another thread that waits for the user. */
    val othersWait = pref("playOthersWait", false)
    val snow = pref("playSnow", false)

    /** What was celebrated before, the newest last, and when it was done in full. */
    val celebrated = pref("playCelebrated", emptyList<String>())
    val lastFull = pref("playLastFull", 0L)

    /** Tasks that ended well, as "day/how many", with the day counted since 1970. */
    val doneToday = pref("playDoneToday", "")
}

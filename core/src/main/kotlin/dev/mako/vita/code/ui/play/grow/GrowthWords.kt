package dev.mako.vita.code.ui.play.grow

import androidx.annotation.StringRes
import dev.mako.vita.code.core.R
import dev.mako.vita.protocol.play.Badge
import dev.mako.vita.protocol.play.Family
import dev.mako.vita.protocol.play.Find
import dev.mako.vita.protocol.play.Wear
import dev.mako.vita.protocol.play.Wish

private class Words(@param:StringRes val title: Int, @param:StringRes val about: Int)

@get:StringRes val Badge.title: Int get() = badges.getValue(id.key).title

/** What it is for. How much of it is needed stands in its steps. */
@get:StringRes val Badge.about: Int get() = badges.getValue(id.key).about
@get:StringRes val Find.title: Int get() = finds.getValue(id.key).title
@get:StringRes val Find.about: Int get() = finds.getValue(id.key).about
@get:StringRes val Wish.title: Int get() = wishes.getValue(id.key)
@get:StringRes val Wear.title: Int get() = wears.getValue(id.key)
@get:StringRes val Family.title: Int get() = when (this) {
    Family.Messages -> R.string.growth_family_messages
    Family.Answers -> R.string.growth_family_answers
    Family.Reading -> R.string.growth_family_reading
    Family.Settling -> R.string.growth_family_settling
    Family.Merged -> R.string.growth_family_merged
    Family.Days -> R.string.growth_family_days
    Family.Care -> R.string.growth_family_care
    Family.Pets -> R.string.growth_family_pets
    Family.Finds -> R.string.growth_family_finds
    Family.Wishes -> R.string.growth_family_wishes
    Family.Seasons -> R.string.growth_family_seasons
    Family.Odd -> R.string.growth_family_odd
}

private val badges = mapOf(
    "firstwords" to Words(R.string.growth_badge_firstwords, R.string.growth_badge_firstwords_about),
    "conversation" to Words(R.string.growth_badge_conversation, R.string.growth_badge_conversation_about),
    "planner" to Words(R.string.growth_badge_planner, R.string.growth_badge_planner_about),
    "voice" to Words(R.string.growth_badge_voice, R.string.growth_badge_voice_about),
    "picture" to Words(R.string.growth_badge_picture, R.string.growth_badge_picture_about),
    "polish" to Words(R.string.growth_badge_polish, R.string.growth_badge_polish_about),
    "brief" to Words(R.string.growth_badge_brief, R.string.growth_badge_brief_about),
    "answers" to Words(R.string.growth_badge_answers, R.string.growth_badge_answers_about),
    "questions" to Words(R.string.growth_badge_questions, R.string.growth_badge_questions_about),
    "ownwords" to Words(R.string.growth_badge_ownwords, R.string.growth_badge_ownwords_about),
    "no" to Words(R.string.growth_badge_no, R.string.growth_badge_no_about),
    "soon" to Words(R.string.growth_badge_soon, R.string.growth_badge_soon_about),
    "reader" to Words(R.string.growth_badge_reader, R.string.growth_badge_reader_about),
    "readdays" to Words(R.string.growth_badge_readdays, R.string.growth_badge_readdays_about),
    "readfirst" to Words(R.string.growth_badge_readfirst, R.string.growth_badge_readfirst_about),
    "readthree" to Words(R.string.growth_badge_readthree, R.string.growth_badge_readthree_about),
    "settler" to Words(R.string.growth_badge_settler, R.string.growth_badge_settler_about),
    "settledays" to Words(R.string.growth_badge_settledays, R.string.growth_badge_settledays_about),
    "dust" to Words(R.string.growth_badge_dust, R.string.growth_badge_dust_about),
    "clear" to Words(R.string.growth_badge_clear, R.string.growth_badge_clear_about),
    "later" to Words(R.string.growth_badge_later, R.string.growth_badge_later_about),
    "merged" to Words(R.string.growth_badge_merged, R.string.growth_badge_merged_about),
    "green" to Words(R.string.growth_badge_green, R.string.growth_badge_green_about),
    "reviews" to Words(R.string.growth_badge_reviews, R.string.growth_badge_reviews_about),
    "changes" to Words(R.string.growth_badge_changes, R.string.growth_badge_changes_about),
    "approved" to Words(R.string.growth_badge_approved, R.string.growth_badge_approved_about),
    "bothsides" to Words(R.string.growth_badge_bothsides, R.string.growth_badge_bothsides_about),
    "days" to Words(R.string.growth_badge_days, R.string.growth_badge_days_about),
    "together" to Words(R.string.growth_badge_together, R.string.growth_badge_together_about),
    "dayoff" to Words(R.string.growth_badge_dayoff, R.string.growth_badge_dayoff_about),
    "twooff" to Words(R.string.growth_badge_twooff, R.string.growth_badge_twooff_about),
    "weekoff" to Words(R.string.growth_badge_weekoff, R.string.growth_badge_weekoff_about),
    "quiet" to Words(R.string.growth_badge_quiet, R.string.growth_badge_quiet_about),
    "strokes" to Words(R.string.growth_badge_strokes, R.string.growth_badge_strokes_about),
    "plays" to Words(R.string.growth_badge_plays, R.string.growth_badge_plays_about),
    "treats" to Words(R.string.growth_badge_treats, R.string.growth_badge_treats_about),
    "caredays" to Words(R.string.growth_badge_caredays, R.string.growth_badge_caredays_about),
    "allcare" to Words(R.string.growth_badge_allcare, R.string.growth_badge_allcare_about),
    "named" to Words(R.string.growth_badge_named, R.string.growth_badge_named_about),
    "grown" to Words(R.string.growth_badge_grown, R.string.growth_badge_grown_about),
    "raised" to Words(R.string.growth_badge_raised, R.string.growth_badge_raised_about),
    "grownups" to Words(R.string.growth_badge_grownups, R.string.growth_badge_grownups_about),
    "met" to Words(R.string.growth_badge_met, R.string.growth_badge_met_about),
    "companion" to Words(R.string.growth_badge_companion, R.string.growth_badge_companion_about),
    "wardrobe" to Words(R.string.growth_badge_wardrobe, R.string.growth_badge_wardrobe_about),
    "dressed" to Words(R.string.growth_badge_dressed, R.string.growth_badge_dressed_about),
    "finds" to Words(R.string.growth_badge_finds, R.string.growth_badge_finds_about),
    "wave" to Words(R.string.growth_badge_wave, R.string.growth_badge_wave_about),
    "shore" to Words(R.string.growth_badge_shore, R.string.growth_badge_shore_about),
    "wood" to Words(R.string.growth_badge_wood, R.string.growth_badge_wood_about),
    "sky" to Words(R.string.growth_badge_sky, R.string.growth_badge_sky_about),
    "house" to Words(R.string.growth_badge_house, R.string.growth_badge_house_about),
    "rare" to Words(R.string.growth_badge_rare, R.string.growth_badge_rare_about),
    "wishes" to Words(R.string.growth_badge_wishes, R.string.growth_badge_wishes_about),
    "allwishes" to Words(R.string.growth_badge_allwishes, R.string.growth_badge_allwishes_about),
    "wishdays" to Words(R.string.growth_badge_wishdays, R.string.growth_badge_wishdays_about),
    "variety" to Words(R.string.growth_badge_variety, R.string.growth_badge_variety_about),
    "months" to Words(R.string.growth_badge_months, R.string.growth_badge_months_about),
    "solstice" to Words(R.string.growth_badge_solstice, R.string.growth_badge_solstice_about),
    "equinox" to Words(R.string.growth_badge_equinox, R.string.growth_badge_equinox_about),
    "newyear" to Words(R.string.growth_badge_newyear, R.string.growth_badge_newyear_about),
    "birthday" to Words(R.string.growth_badge_birthday, R.string.growth_badge_birthday_about),
    "fullmoon" to Words(R.string.growth_badge_fullmoon, R.string.growth_badge_fullmoon_about),
    "echo" to Words(R.string.growth_badge_echo, R.string.growth_badge_echo_about),
    "clock" to Words(R.string.growth_badge_clock, R.string.growth_badge_clock_about),
    "tickled" to Words(R.string.growth_badge_tickled, R.string.growth_badge_tickled_about),
    "fed" to Words(R.string.growth_badge_fed, R.string.growth_badge_fed_about),
    "single" to Words(R.string.growth_badge_single, R.string.growth_badge_single_about),
    "friday" to Words(R.string.growth_badge_friday, R.string.growth_badge_friday_about),
    "leapday" to Words(R.string.growth_badge_leapday, R.string.growth_badge_leapday_about),
    "power" to Words(R.string.growth_badge_power, R.string.growth_badge_power_about),
    "sock" to Words(R.string.growth_badge_sock, R.string.growth_badge_sock_about),
)

private val finds = mapOf(
    "thread" to Words(R.string.growth_find_thread, R.string.growth_find_thread_about),
    "foam" to Words(R.string.growth_find_foam, R.string.growth_find_foam_about),
    "echo" to Words(R.string.growth_find_echo, R.string.growth_find_echo_about),
    "ripple" to Words(R.string.growth_find_ripple, R.string.growth_find_ripple_about),
    "bottle" to Words(R.string.growth_find_bottle, R.string.growth_find_bottle_about),
    "bubble" to Words(R.string.growth_find_bubble, R.string.growth_find_bubble_about),
    "glow" to Words(R.string.growth_find_glow, R.string.growth_find_glow_about),
    "tide" to Words(R.string.growth_find_tide, R.string.growth_find_tide_about),
    "seaglass" to Words(R.string.growth_find_seaglass, R.string.growth_find_seaglass_about),
    "whelk" to Words(R.string.growth_find_whelk, R.string.growth_find_whelk_about),
    "pebble" to Words(R.string.growth_find_pebble, R.string.growth_find_pebble_about),
    "cork" to Words(R.string.growth_find_cork, R.string.growth_find_cork_about),
    "rope" to Words(R.string.growth_find_rope, R.string.growth_find_rope_about),
    "sanddollar" to Words(R.string.growth_find_sanddollar, R.string.growth_find_sanddollar_about),
    "pearl" to Words(R.string.growth_find_pearl, R.string.growth_find_pearl_about),
    "compass" to Words(R.string.growth_find_compass, R.string.growth_find_compass_about),
    "acorn" to Words(R.string.growth_find_acorn, R.string.growth_find_acorn_about),
    "cone" to Words(R.string.growth_find_cone, R.string.growth_find_cone_about),
    "mapleseed" to Words(R.string.growth_find_mapleseed, R.string.growth_find_mapleseed_about),
    "moss" to Words(R.string.growth_find_moss, R.string.growth_find_moss_about),
    "hazelnut" to Words(R.string.growth_find_hazelnut, R.string.growth_find_hazelnut_about),
    "bark" to Words(R.string.growth_find_bark, R.string.growth_find_bark_about),
    "clover" to Words(R.string.growth_find_clover, R.string.growth_find_clover_about),
    "amber" to Words(R.string.growth_find_amber, R.string.growth_find_amber_about),
    "feather" to Words(R.string.growth_find_feather, R.string.growth_find_feather_about),
    "kite" to Words(R.string.growth_find_kite, R.string.growth_find_kite_about),
    "cloud" to Words(R.string.growth_find_cloud, R.string.growth_find_cloud_about),
    "hailstone" to Words(R.string.growth_find_hailstone, R.string.growth_find_hailstone_about),
    "dandelion" to Words(R.string.growth_find_dandelion, R.string.growth_find_dandelion_about),
    "balloon" to Words(R.string.growth_find_balloon, R.string.growth_find_balloon_about),
    "star" to Words(R.string.growth_find_star, R.string.growth_find_star_about),
    "moon" to Words(R.string.growth_find_moon, R.string.growth_find_moon_about),
    "button" to Words(R.string.growth_find_button, R.string.growth_find_button_about),
    "sock" to Words(R.string.growth_find_sock, R.string.growth_find_sock_about),
    "marble" to Words(R.string.growth_find_marble, R.string.growth_find_marble_about),
    "thimble" to Words(R.string.growth_find_thimble, R.string.growth_find_thimble_about),
    "paperclip" to Words(R.string.growth_find_paperclip, R.string.growth_find_paperclip_about),
    "teaspoon" to Words(R.string.growth_find_teaspoon, R.string.growth_find_teaspoon_about),
    "key" to Words(R.string.growth_find_key, R.string.growth_find_key_about),
    "bolt" to Words(R.string.growth_find_bolt, R.string.growth_find_bolt_about),
)

private val wishes = mapOf(
    "stroke" to R.string.growth_wish_stroke,
    "cuddle" to R.string.growth_wish_cuddle,
    "play" to R.string.growth_wish_play,
    "romp" to R.string.growth_wish_romp,
    "treat" to R.string.growth_wish_treat,
    "picnic" to R.string.growth_wish_picnic,
    "allcare" to R.string.growth_wish_allcare,
    "hello" to R.string.growth_wish_hello,
    "read" to R.string.growth_wish_read,
    "readtwo" to R.string.growth_wish_readtwo,
    "readthree" to R.string.growth_wish_readthree,
    "settle" to R.string.growth_wish_settle,
    "settletwo" to R.string.growth_wish_settletwo,
    "settlethree" to R.string.growth_wish_settlethree,
    "later" to R.string.growth_wish_later,
    "dust" to R.string.growth_wish_dust,
    "plan" to R.string.growth_wish_plan,
    "voice" to R.string.growth_wish_voice,
    "picture" to R.string.growth_wish_picture,
    "polish" to R.string.growth_wish_polish,
    "answer" to R.string.growth_wish_answer,
    "soon" to R.string.growth_wish_soon,
    "ownwords" to R.string.growth_wish_ownwords,
    "review" to R.string.growth_wish_review,
)

private val wears = mapOf(
    "scarf" to R.string.growth_wear_scarf,
    "glasses" to R.string.growth_wear_glasses,
    "cushion" to R.string.growth_wear_cushion,
    "beanie" to R.string.growth_wear_beanie,
    "satchel" to R.string.growth_wear_satchel,
    "bell" to R.string.growth_wear_bell,
    "blossom" to R.string.growth_wear_blossom,
    "strawhat" to R.string.growth_wear_strawhat,
    "rug" to R.string.growth_wear_rug,
    "cape" to R.string.growth_wear_cape,
    "parasol" to R.string.growth_wear_parasol,
    "paperhat" to R.string.growth_wear_paperhat,
    "bowtie" to R.string.growth_wear_bowtie,
    "driftwood" to R.string.growth_wear_driftwood,
    "headphones" to R.string.growth_wear_headphones,
    "leaves" to R.string.growth_wear_leaves,
    "lantern" to R.string.growth_wear_lantern,
    "lights" to R.string.growth_wear_lights,
)

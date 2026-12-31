package app.danfeed.core

/** e621 speaks nearly the same search language as Danbooru, except that General and Sensitive are one rating there. */
fun e621Query(query: String): String = query.split(' ').filter { it.isNotEmpty() }.mapNotNull { w ->
    if (!w.startsWith("rating:")) return@mapNotNull w
    val wanted = w.substringAfter(':').split(',').map { if (it.take(1) == "g") "s" else it.take(1) }.distinct()
    if (wanted.size >= 3) null else "rating:" + wanted.joinToString(",")
}.joinToString(" ")

/** These stand where an artist would, but aren't one. */
private val NO_ARTIST = setOf("conditional_dnp", "avoid_posting", "unknown_artist", "third-party_edit", "sound_warning", "epilepsy_warning", "anonymous_artist", "jumpscare_warning")
fun realArtists(names: List<String>) = names.filter { it !in NO_ARTIST }

/** What to offer someone new there. */
val E621_PICKS = listOf(
    "Species" to "wolf fox dragon domestic_cat domestic_dog rabbit horse bird bear deer tiger lion goat shark lizard snake hyena raccoon otter kobold red_panda snow_leopard sergal protogen avali",
    "Series" to "pokemon my_little_pony sonic_the_hedgehog_(series) undertale_(series) digimon animal_crossing zootopia helluva_boss five_nights_at_freddy's star_fox mario_bros disney",
    "Characters" to "judy_hopps nick_wilde rouge_the_bat loona_(helluva_boss) twilight_sparkle_(mlp) rainbow_dash_(mlp) fluttershy_(mlp) sonic_the_hedgehog shadow_the_hedgehog toriel krystal_(star_fox) fox_mccloud isabelle_(animal_crossing) bowser legoshi_(beastars)",
).map { (title, names) -> title to names.split(' ') }

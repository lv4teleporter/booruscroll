package app.danfeed.core

/** One entry of the autocomplete list. Categories: 0 general, 1 artist, 3 series, 4 character, 5 meta, and 2 species (e621 only). */
class Tag(val name: String, val category: Int, val count: Int, val aliases: List<String> = emptyList())
class Suggestion(val tag: Tag, val via: String?)

private val HIDDEN = Regex("(^|[_\\-(])(loli|lolicon|lolidom|shota|shotacon|toddlercon|cub)($|[_\\-)])")
fun isHidden(name: String, category: Int) = category == 0 && HIDDEN.containsMatchIn(name)

fun parseTags(lines: Sequence<String>): List<Tag> = lines.filter { it.isNotEmpty() }.map { line ->
    val p = line.split('\t')
    Tag(p[0], p[1].toInt(), p[2].toInt(), p.getOrNull(3)?.takeIf { it.isNotEmpty() }?.split(',') ?: emptyList())
}.toList()

/** The list is ordered by post count; that decides ties. */
fun suggestTags(list: List<Tag>, text: String, n: Int): List<Suggestion> {
    val q = text.trim().lowercase().replace(Regex("\\s+"), "_")
    if (q.isEmpty()) return emptyList()
    val found = ArrayList<Pair<Suggestion, Double>>()
    for (t in list) {
        var via: String? = null
        val rank = when {
            t.name == q -> Double.MAX_VALUE
            t.name.startsWith(q) -> t.count.toDouble()
            t.name.contains("_$q") || t.name.contains("($q") -> t.count / 2.0
            else -> { via = t.aliases.firstOrNull { it.startsWith(q) }; if (via == null) continue; if (via == q) t.count.toDouble() else t.count / 2.0 }
        }
        if (!isHidden(t.name, t.category)) found += Suggestion(t, via) to rank
    }
    return found.sortedByDescending { it.second }.take(n).map { it.first }
}

/** To choose from in the setup: two or three well-known characters from each of many series, by Danbooru's names. */
val KNOWN_CHARACTERS = ("hatsune_miku megurine_luka hakurei_reimu kirisame_marisa izayoi_sakuya artoria_pendragon_(fate) jeanne_d'arc_alter_(fate) scathach_(fate) " +
    "link princess_zelda tifa_lockhart cloud_strife aerith_gainsborough 2b_(nier:automata) a2_(nier:automata) cynthia_(pokemon) nessa_(pokemon) " +
    "frieren fern_(sousou_no_frieren) makima_(chainsaw_man) power_(chainsaw_man) nami_(one_piece) nico_robin roronoa_zoro gojou_satoru getou_suguru " +
    "chun-li cammy_white lucina_(fire_emblem) edelgard_von_hresvelg texas_(arknights) w_(arknights) ahri_(league_of_legends) jinx_(league_of_legends) d.va_(overwatch) tracer_(overwatch)").split(' ')

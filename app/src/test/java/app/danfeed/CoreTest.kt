package app.danfeed

import app.danfeed.core.*
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CoreTest {
    private var next = 1
    private fun post(general: String = "", artist: String = "", character: String = "", series: String = "", rating: String = "g", score: Int = 10,
                     favs: Int = 10, ext: String = "jpg", uploader: Int = 1, years: Int = 0): Post {
        fun w(s: String) = s.split(' ').filter { it.isNotEmpty() }
        val id = next++
        return Post(id, System.currentTimeMillis() - years * 366L * DAY, score, favs, rating, "", null, uploader, ext, 1, "https://x/$id", null, 100, 100,
            false, false, false, false, (w(general) + w(artist) + w(character) + w(series)).toSet(), w(artist), w(character), w(series), w(general), emptyMap())
    }
    private fun item(p: Post, source: String = "tags") = Item(p).apply { sources += source }

    private val counts = mapOf("1girl" to 8_800_000, "solo" to 7_000_000, "scenery" to 78_000, "clockwork" to 3_000, "hat" to 1_790_000, "car" to 40_000)
    private val likes = List(20) { i -> Signal(post("1girl solo " + if (i % 2 == 1) "scenery" else "clockwork", artist = if (i < 6) "alice" else "x$i").doc, 1.0) }
    private val taste = buildTaste(likes, emptyList(), counts)
    private fun s(tags: String, t: Taste = taste) = contentScore(post(tags).doc, t)

    @Test fun tasteFavorsRareLikedTags() {
        assertTrue(taste.weights.getValue("clockwork") > 5 * (taste.weights["1girl"] ?: 0.0))
        assertTrue(s("1girl clockwork") > s("1girl hat"))
        assertTrue(abs(s("1girl solo scenery") - 1) < 0.4)
    }
    @Test fun dislikesCountWithoutHurtingLikedTags() {
        val t = buildTaste(likes, List(3) { Signal(post("1girl car").doc, 1.0) }, counts)
        assertTrue(t.weights.getValue("car") < 0 && s("car", t) < 0)
        assertTrue(s("1girl clockwork", t) > 0.8 * s("1girl clockwork"))
    }
    @Test fun artists() {
        assertTrue(artistScore(post(artist = "alice").doc, taste, emptySet()) > 0.5)
        assertEquals(0.0, artistScore(post(artist = "bob").doc, taste, emptySet()), 0.0)
        assertEquals(1.0, artistScore(post(artist = "bob").doc, taste, setOf("bob")), 0.0)
    }
    @Test fun feedMixesArtistsAndExplores() {
        val pool = List(12) { item(post("clockwork", artist = "alice")) } + List(12) { item(post("scenery", artist = "b$it")) } +
            List(6) { item(post("hat", artist = "p$it", score = 500), "popular") }
        val mixed = mixFeed(pool, 16, ArrayList(), 0) { scoreItem(it, taste, emptySet()) }
        assertEquals(16, mixed.size)
        assertEquals(16, mixed.map { it.post.id }.toSet().size)
        assertTrue(mixed.zipWithNext().none { (a, b) -> a.post.artist == b.post.artist })
        assertTrue(mixed[7].explore && mixed[15].explore && mixed.count { it.explore } == 2)
    }
    @Test fun neighborsPreferSharedObscurePosts() {
        val favs = listOf(1 to 1, 1 to 2, 2 to 3, 9 to 1).map { (u, p) -> Favorite(0, u, p) }
        val found = findNeighbors(favs, mapOf(1 to 5, 2 to 5, 3 to 5000), 9, 10)
        assertEquals(listOf(1, 2), found.map { it.id })
    }
    @Test fun blacklist() {
        fun hit(rules: String, p: Post) = isBlacklisted(p, parseBlacklist(rules))
        assertTrue(hit("hat car", post("hat car solo"))); assertFalse(hit("hat car", post("hat")))
        assertTrue(hit("furry -rating:g", post("furry", rating = "e"))); assertFalse(hit("furry -rating:g", post("furry")))
        assertTrue(hit("~a ~b", post("b"))); assertFalse(hit("~a ~b", post("c")))
        assertTrue(hit("score:<5", post(score = 1))); assertFalse(hit("score:<5", post(score = 9)))
        assertTrue(hit("cat_*", post("cat_ears"))); assertTrue(hit("HAT # comment", post("hat"))); assertFalse(hit("# hat", post("hat")))
        assertTrue(hit("filetype:gif,mp4", post(ext = "mp4"))); assertTrue(hit("uploaderid:7", post(uploader = 7)))
    }
    @Test fun blacklistEdits() {
        val mine = "guro\nfurry -rating:g\n\n# note\nhat car"
        assertEquals("$mine\nhat", editBlacklist(mine, "hat", true))
        assertEquals(mine, editBlacklist(mine, "GURO", true))
        assertEquals(mine, editBlacklist("$mine\nhat", "hat", false))
        assertEquals("hat", editBlacklist("", "hat", true))
    }
    @Test fun exclusionsAlwaysApply() {
        val all = setOf("g", "s", "q", "e")
        assertFalse(isAllowed(post("loli"), all, emptySet(), emptyList()))
        assertFalse(isAllowed(post("child", rating = "e"), all, emptySet(), emptyList()))
        assertFalse(isAllowed(post("aged_down", rating = "q"), all, emptySet(), emptyList()))
        assertTrue(isAllowed(post("child"), all, emptySet(), emptyList()))
        assertFalse(isAllowed(post("hat", rating = "e"), setOf("g"), emptySet(), emptyList()))
        assertFalse(isAllowed(post("hat", artist = "bob"), all, setOf("bob"), emptyList()))
    }
    @Test fun bookmarksCountLikeFavorites() {
        fun doc(id: Int, tag: String) = Doc(id, listOf("by_$tag"), emptyList(), emptyList(), listOf(tag), 1)
        val all = signals(listOf(doc(1, "a"), doc(2, "b")), listOf(doc(2, "b"), doc(3, "c")), listOf(Signal(doc(3, "c"), 1.0), Signal(doc(1, "a"), .15), Signal(doc(4, "d"), 1.0)))
        assertEquals(listOf(2, 3, 1, 4), all.map { it.doc.id }) // each once
        assertEquals(1.0, all[0].w, 0.001); assertTrue(all[1].w in .99..1.0); assertEquals(1.0, all[2].w, 0.001)
        val taste = buildTaste(all, emptyList(), emptyMap())
        assertEquals(taste.weights.getValue("a"), taste.weights.getValue("b"), 0.001); assertEquals(taste.artists.getValue("by_d"), taste.artists.getValue("by_c"), 0.01)
    }
    @Test fun pixivPicturesLeadToTheirPage() {
        fun leads(id: Int, source: String) = assertEquals("https://www.pixiv.net/artworks/$id", sourcePage(source))
        leads(118631512, "https://i.pximg.net/img-original/img/2024/05/11/17/25/32/118631512_p0.jpg")
        leads(132665200, "https://i.pximg.net/img-original/img/2025/07/13/22/55/25/132665200_p13.png")
        leads(151397052, "https://i.pximg.net/img-master/img/2026/10/29/00/46/33/151397052_p0_master1200.webp")
        leads(151397052, "https://i.pximg.net/c/600x600/img-master/img/2026/10/29/00/46/33/151397052_p0_master1200.jpg")
        leads(153953564, "https://i.pximg.net/img-zip-ugoira/img/2026/12/31/10/07/16/153953564_ugoira1920x1080.zip?original")
        leads(12345678, "http://img42.pixiv.net/img/some_name/12345678_big_p1.jpg")
        leads(1234567, "http://i2.pixiv.net/img07/img/some_name/1234567.png")
        for (same in listOf("https://www.pixiv.net/artworks/118631512", "https://x.com/a/status/123", "", "a book",
            "https://pixiv.pximg.net/fanbox/public/images/creator/874633/profile/UZf2.jpeg",
            "https://i.pximg.net/user-profile/img/2020/01/01/00/00/00/12345_p1.jpg",
            "https://i.pximg.net/novel-cover-original/img/2020/01/01/00/00/00/12345_p1.jpg")) assertEquals(same, sourcePage(same))
    }
    @Test fun autocomplete() {
        val list = parseTags(sequenceOf("hatsune_miku\t4\t100\tmiku_hatsune", "x_loli\t0\t99\t", "scenery\t0\t50\tscenic", "hat\t0\t40\t", "miku_(other)\t4\t9\t"))
        fun names(q: String) = suggestTags(list, q, 5).map { it.tag.name }
        assertEquals(listOf("hatsune_miku", "miku_(other)"), names("miku"))
        assertEquals(listOf("hat", "hatsune_miku"), names("hat"))
        assertEquals(listOf("hatsune_miku"), names("hatsune mi"))
        assertEquals("scenic", suggestTags(list, "scenic", 5)[0].via)
        assertTrue(names("lol").isEmpty() && names("x_l").isEmpty())
    }

    @Test fun seenPostsComeBackAfterAMonth() {
        var today = 100L
        val seen = SeenPosts(keepDays = 30, most = 10) { today }
        assertTrue(seen.add(1, today)); assertFalse(seen.add(1, today))
        assertTrue(1 in seen); assertFalse(2 in seen)
        today = 129; assertTrue(1 in seen); assertEquals(listOf(1 to 100L), seen.all())
        today = 130; assertFalse(1 in seen); assertTrue(seen.all().isEmpty())
        assertTrue(seen.add(1, today)); assertTrue(1 in seen) // seen again, away again
        seen.clear(); assertFalse(1 in seen)
    }

    @Test fun trendingNeedsSeveralArtistsAndIgnoresSize() {
        val popular = List(6) { post(artist = "a$it", character = "rising_star", series = "huge_game") } + // one busy character
            List(6) { post(artist = "b$it", character = "side_$it", series = "huge_game") } +
            List(9) { post(artist = "spammer", character = "own_character") } +
            List(4) { post(artist = "c$it", character = "duo_a duo_b", series = "original") }
        val names = trendCandidates(popular)
        assertTrue("own_character" !in names && "original" !in names)
        val totals = mapOf("rising_star" to 200, "huge_game" to 500_000, "duo_a" to 100, "duo_b" to 5_000)
        val found = trending(popular, totals)
        assertEquals(listOf("rising_star", "duo_a", "huge_game"), found.map { it.name }) // duo_b is always with duo_a
        assertEquals(listOf(6, 4, 12), found.map { it.posts })
        assertTrue(trending(emptyList(), emptyMap()).isEmpty())
    }

    @Test fun feedSpacesOutArtistsCharactersAndReasons() {
        fun about(tag: String, n: Int, artist: (Int) -> String) = List(n) { i -> item(post("clockwork scenery", artist = artist(i), character = tag, series = "s_$tag")).apply { reasons["tags"] = "Because you like $tag" } }
        val pool = about("favorite", 30) { "x$it" } + about("busy", 20) { "same_artist" } + (0 until 14).flatMap { t -> about("t$t", 6) { "a$t-$it" } }
        val recent = ArrayList<Item>(); val left = pool.toMutableList(); val shown = ArrayList<Item>()
        repeat(4) { shown += mixFeed(left, 10, recent, shown.size) { scoreItem(it, taste, emptySet()) + if ("favorite" in it.doc.ch) 2 else 0 }.also { left.removeAll(it) } } // across batches, too
        shown.forEachIndexed { i, item ->
            val before = shown.subList(maxOf(0, i - 9), i)
            assertTrue(before.none { b -> b.why == item.why || b.doc.ch.any { it in item.doc.ch } || b.post.artist == item.post.artist })
        }
        assertTrue(shown.count { "favorite" in it.doc.ch } >= 3) // liked things still come back
        assertEquals(5, mixFeed(about("only", 5) { "one" }, 5, ArrayList(), 0) { 0.0 }.size) // nothing else? then repeats are fine
    }
    @Test fun searchesAreSpread() {
        val found = List(10) { post(artist = "alice", character = "c$it") } + List(10) { post(artist = "b$it", character = "star") }
        assertEquals(listOf("alice", "alice", "b0", "b1", "b2"), spread(found, 2, 3, 10).map { it.artist })
        assertEquals(4, spread(found, 2, 3, 4).size)
    }

    @Test fun halfTheFeedIsForNewArtists() {
        val known = List(60) { item(post("clockwork", artist = "known$it"), "artist").apply { reasons["artist"] = "You like known$it" } }
        val liked = List(20) { item(post("hat", artist = "new$it"), "people").apply { reasons["people"] = PEOPLE } }
        val other = List(20) { item(post("hat", artist = "other$it"), "tags").apply { reasons["tags"] = "Because you like t$it" } }
        val popular = List(20) { item(post("hat", artist = "p$it", score = 500), "popular").apply { reasons["popular"] = POPULAR } }
        val isNew = { i: Item -> !i.post.artist!!.startsWith("known") }
        val shown = mixFeed(known + liked + other + popular, 40, ArrayList(), 0, isNew) { if (isNew(it)) 0.0 else 2.0 }
        assertEquals(20, shown.count(isNew))
        assertEquals(10, shown.count { it.why == PEOPLE })
    }

    @Test fun oldPostsAreSprinkledIn() {
        val new = List(120) { item(post("clockwork", artist = "n$it")).apply { reasons["tags"] = "Because you like t$it" } }
        val old = List(40) { item(post("clockwork", artist = "o$it", years = 5 + it % 12), "older").apply { reasons["older"] = "From back then, because you like o$it" } }
        for (bonus in listOf(-1.0, 3.0)) { // liked less or much more than the rest: about as many either way
            val left = (new + old).toMutableList(); val recent = ArrayList<Item>(); val shown = ArrayList<Item>()
            repeat(6) { shown += mixFeed(left, 10, recent, shown.size, oldEvery = 12) { if (it.post.isOld()) bonus else 0.0 }.also { left.removeAll(it) } }
            val at = shown.indices.filter { shown[it].post.isOld() }
            assertTrue("$at", at.size in 4..6)
            assertTrue("$at", at.zipWithNext().all { (a, b) -> b - a > 10 })
        }
        assertEquals(5, mixFeed(old.take(5), 5, ArrayList(), 0, oldEvery = 12) { 0.0 }.size)
    }
}

class GelbooruTest {
    private val now = java.time.Instant.parse("2026-12-30T00:00:00Z").toEpochMilli()
    private fun q(s: String) = gelbooruQuery(s, 77, now) { gelbooruIdAt(it) }

    @Test fun searchesAreTranslated() {
        assertEquals("{a ~ b} -rating:questionable -rating:explicit -loli", q("~a ~b rating:g,s -fav:me -loli"))
        assertEquals("a rating:general", q("~a rating:g"))
        assertEquals("a", q("a rating:g,s,q,e"))
        assertEquals("a sort:score", q("a order:score"))
        assertEquals("fav:77 sort:score", q("fav:#77 order:score")); assertEquals("fav:77", q("ordfav:#77"))
        assertEquals("a score:>=3 1girl", q("a score:>=3 1girl"))
        assertEquals("sort:score id:>" + gelbooruIdAt(now - 2 * DAY), q("order:rank"))
    }
    @Test fun agesBecomePostNumbers() {
        val fourYears = q("a age:>48mo").substringAfter("id:<").toInt() // January 2023
        assertTrue("$fourYears", fourYears in 8_000_000..8_250_000)
        val today = q("age:<1d order:score").substringAfter("id:>").substringBefore(' ').toInt()
        assertTrue("$today", today in 15_580_000..15_601_900)
        assertTrue(gelbooruIdAt(now + 30 * DAY) in 15_700_000..15_900_000) // goes on at the same pace
        assertEquals(1, gelbooruIdAt(0))
        assertEquals(17_000_000, gelbooruIdAt(now + 100 * DAY, now + 100 * DAY to 17_000_000)) // and follows what has been seen
    }
    @Test fun safebooruHasItsOwnWays() {
        fun q(s: String) = gelbooruQuery(s, null, now, safebooru = true) { gelbooruIdAt(it, null, SAFEBOORU_NUMBERS) }
        assertEquals("( a ~ b ) -loli", q("~a ~b rating:g,s -loli"))
        assertEquals("a sort:score", q("~a rating:g,s order:score"))
        val threeYears = q("a age:>36mo").substringAfter("id:<").toInt() // around New Year 2024
        assertTrue("$threeYears", threeYears in 4_600_000..4_800_000)
        val today = q("age:<2d order:score").substringAfter("id:>").substringBefore(' ').toInt()
        assertTrue("$today", today in 7_440_000..7_477_000)
    }
}

class E621Test {
    @Test fun ratingsAreTranslated() {
        assertEquals("a rating:s", e621Query("a rating:g,s")); assertEquals("a rating:s", e621Query("a rating:g"))
        assertEquals("rating:q,e ~a ~b", e621Query("rating:q,e ~a ~b")); assertEquals("a rating:s,q", e621Query("a rating:g,s,q"))
        assertEquals("a order:score", e621Query("a rating:g,s,q,e order:score"))
    }
    @Test fun warningsAreNoArtists() = assertEquals(listOf("fuf"), realArtists(listOf("sound_warning", "fuf", "conditional_dnp")))
    @Test fun youngOnesNeverShow() {
        fun post(rating: String, vararg tags: String) = Post(1, 0, 0, 0, rating, "", null, 0, "png", 0, "f", "f", 1, 1, false, false, false, false, tags.toSet(), emptyList(), emptyList(), emptyList(), tags.toList(), emptyMap())
        assertTrue(isExcluded(post("g", "cub"))); assertTrue(isExcluded(post("e", "young"))); assertTrue(isExcluded(post("q", "young")))
        assertFalse(isExcluded(post("g", "young"))); assertFalse(isExcluded(post("e", "wolf")))
        assertTrue(isHidden("cub", 0)); assertFalse(isHidden("cuban", 0))
    }
}

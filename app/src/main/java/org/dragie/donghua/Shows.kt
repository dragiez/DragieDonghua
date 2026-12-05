package org.dragie.donghua

import org.json.JSONObject
import java.time.LocalDate
import kotlin.math.abs

enum class ContentType { SERIES, MOVIE }

/** A show in the user's collection: one of the bundled shows, or one added from the site's search. */
class Series(
    val key: String,
    val slug: String,
    val title: String,
    val originalTitle: String,
    val year: Int?,
    val genre: String,
    val synopsis: String,
    val season: Int? = null,
    val posterUrl: String? = null,
    val backdropUrl: String? = null,
    /** TVmaze show id for air dates, once found. */
    val tvmazeId: Int? = null,
    /** Whether TVmaze has already been searched for this show. */
    val tvmazeChecked: Boolean = false,
    /** Episode post slug prefix, used when the series page's episode list is empty. */
    val episodeSlug: String? = null,
    val searchQuery: String? = null,
    val contentType: ContentType? = null
) {
    val url get() = "${CatalogSource.ROOT}/anime/$slug/"

    val builtin get() = Builtin.entries.firstOrNull { it.key == key }

    // Old collections did not save the site's type. Recognise movie markers until refreshed.
    val isMovie get() = contentType == ContentType.MOVIE || (contentType == null &&
        Regex("""\bmovie\b""", RegexOption.IGNORE_CASE).containsMatchIn("$slug $title $originalTitle"))

    /** Display title split over two lines for the featured banner. */
    val bannerTitle get() = builtin?.banner ?: title.uppercase(java.util.Locale.US).let { upper ->
        val words = upper.split(' ')
        if (words.size < 2) upper else {
            val half = words.size / 2 + words.size % 2
            words.take(half).joinToString(" ") + "\n" + words.drop(half).joinToString(" ")
        }
    }

    /** Shows whose newest episodes are often missing from TVmaze, so the site's posting date fills in. */
    val usesPostingDates get() = builtin == null || builtin == Builtin.MARTIAL

    fun withTvmaze(id: Int?) = Series(key, slug, title, originalTitle, year, genre, synopsis, season,
        posterUrl, backdropUrl, id, true, episodeSlug, searchQuery, contentType)

    fun withArt(poster: String?, backdrop: String?) = Series(key, slug, title, originalTitle, year, genre, synopsis, season,
        poster, backdrop, tvmazeId, tvmazeChecked, episodeSlug, searchQuery, contentType)

    fun withType(type: ContentType) = Series(key, slug, title, originalTitle, year, genre, synopsis, season,
        posterUrl, backdropUrl, tvmazeId, tvmazeChecked, episodeSlug, searchQuery, type)

    override fun equals(other: Any?) = other is Series && other.key == key
    override fun hashCode() = key.hashCode()
    override fun toString() = key

    fun toJson(): JSONObject = JSONObject().apply {
        put("key", key); put("slug", slug); put("title", title); put("originalTitle", originalTitle)
        year?.let { put("year", it) }
        put("genre", genre); put("synopsis", synopsis)
        season?.let { put("season", it) }
        posterUrl?.let { put("posterUrl", it) }
        backdropUrl?.let { put("backdropUrl", it) }
        tvmazeId?.let { put("tvmazeId", it) }
        put("tvmazeChecked", tvmazeChecked)
        episodeSlug?.let { put("episodeSlug", it) }
        searchQuery?.let { put("searchQuery", it) }
        contentType?.let { put("contentType", it.name) }
    }

    companion object {
        fun fromJson(json: JSONObject): Series {
            fun text(name: String) = if (json.has(name) && !json.isNull(name)) json.getString(name) else null
            fun number(name: String) = if (json.has(name) && !json.isNull(name)) json.optInt(name) else null
            return Series(
                json.getString("key"), json.getString("slug"), json.getString("title"),
                json.optString("originalTitle"), number("year"), json.optString("genre"), json.optString("synopsis"),
                number("season"), text("posterUrl"), text("backdropUrl"), number("tvmazeId"),
                json.optBoolean("tvmazeChecked"), text("episodeSlug"), text("searchQuery"),
                text("contentType")?.let { runCatching { ContentType.valueOf(it) }.getOrNull() }
            )
        }
    }
}

/** The starter shows, which ship with episode lists and hand-checked dates. Their artwork comes from the site. */
enum class Builtin(val key: String, val banner: String, private val make: () -> Series) {
    RENEGADE("renegade", "RENEGADE\nIMMORTAL", {
        Series("renegade", "renegade-immortal-xian-ni", "Renegade Immortal", "Xian Ni", 2023, "Cultivation",
            "Denied a place among cultivators, Wang Lin takes a different path to immortality. Every step toward greater power asks him to give up something he cannot get back.",
            tvmazeId = 71544, tvmazeChecked = true)
    }),
    TIMESCAPE("timescape", "BEYOND THE\nTIMESCAPE", {
        Series("timescape", "beyond-the-timescape-2025", "Beyond the Timescape", "Guangyin Zhi Wai", 2025, "Dark fantasy",
            "An eye in the broken sky has made whole regions uninhabitable. Xu Qing survives on the edges of those forbidden lands and learns to use the forces that destroyed them.",
            tvmazeId = 89284, tvmazeChecked = true)
    }),
    WALKER("walker", "SPIRIT REALM\nWALKER", {
        Series("walker", "spirit-realm-walker", "Spirit Realm Walker", "Ling Jing Xing Zhe", 2026, "Supernatural",
            "A strange card pulls Zhang Yuanqing into a realm hidden behind everyday life. To make it home, he must clear its trials and uncover the rules before they kill him.",
            tvmazeId = 92283, tvmazeChecked = true)
    }),
    MARTIAL("martial", "MARTIAL\nUNIVERSE", {
        Series("martial", "martial-universe-season-7-wu-dong-qian-kun-2026", "Martial Universe", "Wu Dong Qian Kun", 2026, "Martial arts",
            "Fresh from victory in the Hundred Dynasty Battle, Lin Dong joins the Dao Sect as a disciple of the fallen Desolate Hall and sets out to master the ancient Great Desolation Scripture.",
            season = 7, tvmazeId = 48793, tvmazeChecked = true,
            episodeSlug = "martial-universe-wu-dong-qian-kun-season-7-episode-", searchQuery = "martial universe season 7 episode")
    });

    val series get() = make()

    companion object {
        val defaults get() = entries.map { it.series }
        fun bySlug(slug: String) = entries.firstOrNull { it.series.slug == slug }
    }
}

/** One result from the site's search. */
data class ShowResult(val url: String, val slug: String, val title: String, val poster: String?, val kind: String, val status: String)

internal data class ShowTitle(val title: String, val original: String, val season: Int?, val year: Int?)

/**
 * Splits a site title such as "Martial Universe [Wu Dong Qian Kun] Season 7" or
 * "Perfect World (Wanmei Shijie)" into its English title, Chinese title and season.
 */
internal fun parseShowTitle(raw: String): ShowTitle {
    var text = raw.trim()
    val year = Regex("""\((\d{4})\)""").find(text)?.groupValues?.get(1)?.toIntOrNull()
    text = text.replace(Regex("""\(\d{4}\)"""), " ")
    val season = Regex("""\bSeason\s+(\d+)\b""", RegexOption.IGNORE_CASE).find(text)?.groupValues?.get(1)?.toIntOrNull()
    text = text.replace(Regex("""\bSeason\s+\d+\b""", RegexOption.IGNORE_CASE), " ")
    var original = ""
    val bracket = Regex("""\[([^\]]+)]""").find(text)
    if (bracket != null) {
        original = bracket.groupValues[1].trim()
        text = text.removeRange(bracket.range)
    } else {
        val paren = Regex("""\(([^)]*[A-Za-z][^)]*)\)""").find(text)
        if (paren != null) {
            original = paren.groupValues[1].trim()
            text = text.removeRange(paren.range)
        }
    }
    var title = text.replace(Regex("""\s+"""), " ").trim().trim('-', ':', '–').trim()
    if (title.isEmpty()) { title = original; original = "" }
    return ShowTitle(title, original, season, year)
}

internal data class TvEpisode(val season: Int, val number: Int?, val airDate: LocalDate?)

/**
 * Maps the site's episode numbers to TVmaze air dates. The site often numbers episodes across
 * seasons (Perfect World 288) while TVmaze restarts each season, so the newest site episode is
 * matched to the TVmaze episode that aired closest to its posting date, and numbers are counted
 * from there. Without that anchor the season's own numbers are used.
 */
internal fun alignReleaseDates(tv: List<TvEpisode>, latest: Pair<Int, LocalDate>?, season: Int?): Map<Int, LocalDate> {
    val regular = tv.filter { it.number != null && it.airDate != null }
        .sortedWith(compareBy<TvEpisode> { it.season }.thenBy { it.number })
    if (regular.isEmpty()) return emptyMap()
    if (latest != null) {
        val (number, posted) = latest
        val closest = regular.indices.map { it to abs(regular[it].airDate!!.toEpochDay() - posted.toEpochDay()) }
            .filter { it.second <= 3 }
        val best = closest.minOfOrNull { it.second }
        val anchor = closest.filter { it.second == best }.maxOfOrNull { it.first }
        if (anchor != null) {
            val offset = number - anchor
            return regular.indices.associate { (it + offset) to regular[it].airDate!! }.filterKeys { it > 0 }
        }
    }
    val inSeason = season?.let { wanted -> regular.filter { it.season == wanted } }.orEmpty()
    if (inSeason.isNotEmpty()) return inSeason.associate { it.number!! to it.airDate!! }
    return regular.indices.associate { (it + 1) to regular[it].airDate!! }
}

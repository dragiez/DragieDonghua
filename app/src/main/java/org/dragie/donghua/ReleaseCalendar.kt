package org.dragie.donghua

import android.content.Context
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup
import java.net.URLEncoder
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

class ReleaseCalendar(context: Context) {
    private val prefs = context.getSharedPreferences("release_calendar", Context.MODE_PRIVATE)
    private val bundled = context.assets.open("release-dates.json").bufferedReader().use { JSONObject(it.readText()) }
    private val dates = mutableMapOf<String, JSONObject>()

    private fun entries(series: Series): JSONObject = synchronized(dates) {
        dates.getOrPut(series.key) {
            runCatching { prefs.getString(series.key, null)?.let(::JSONObject) }.getOrNull()
                ?: bundled.optJSONObject(series.key) ?: JSONObject()
        }
    }

    private fun store(series: Series, updated: JSONObject) {
        synchronized(dates) { dates[series.key] = updated }
        prefs.edit().putString(series.key, updated.toString()).apply()
    }

    fun snapshot(series: Series): Map<Int, LocalDate> {
        if (series.isMovie) return emptyMap()
        val entries = entries(series)
        return entries.keys().asSequence().mapNotNull { number ->
            val key = number.toIntOrNull() ?: return@mapNotNull null
            val date = runCatching { LocalDate.parse(entries.getString(number)) }.getOrNull()
            date?.let { key to it }
        }.toMap()
    }

    fun snapshot(shows: List<Series>): Map<Series, Map<Int, LocalDate>> = shows.associateWith(::snapshot)

    fun forget(series: Series) {
        synchronized(dates) { dates.remove(series.key) }
        prefs.edit().remove(series.key).apply()
    }

    fun apply(series: Series, episodes: List<Episode>, fromCache: Boolean = false): List<Episode> {
        if (series.isMovie) return movieReleaseDates(episodes)
        val calendar = entries(series)
        return episodes.map { episode ->
            val number = episode.number.takeWhile(Char::isDigit)
            val scheduled = calendar.optString(number).ifBlank {
                bundled.optJSONObject(series.key)?.optString(number).orEmpty()
            }
            // An undated entry in the cache may still be awaiting player verification.
            if (fromCache) episode.copy(airDate = scheduled.ifBlank { episode.airDate })
            else dateEpisode(episode, scheduled)
        }
    }

    /** Finds the TVmaze id of an animated show by its titles, or null if TVmaze doesn't list it. */
    suspend fun match(series: Series): Int? = withContext(Dispatchers.IO) {
        val queries = listOf(series.originalTitle, series.title).filter { it.isNotBlank() }.distinct()
        for (query in queries) {
            val body = Jsoup.connect("https://api.tvmaze.com/search/shows?q=" + URLEncoder.encode(query, "UTF-8"))
                .ignoreContentType(true).timeout(15_000).execute().body()
            val results = JSONArray(body)
            val shows = (0 until results.length()).mapNotNull { results.optJSONObject(it) }
                .mapNotNull { result -> result.optJSONObject("show")?.let { it to result.optDouble("score") } }
                .filter { (show, _) -> show.optString("type") == "Animation" }
            val best = shows.filter { (show, _) -> show.optString("language") == "Chinese" }.maxByOrNull { it.second }
                ?: shows.maxByOrNull { it.second }?.takeIf { (show, _) ->
                    normalized(show.optString("name")) in queries.map(::normalized)
                }
            if (best != null) return@withContext best.first.getInt("id")
        }
        null
    }

    /** Updates the air dates of a show, using the episodes just read from the site to line up numbering. */
    suspend fun refresh(series: Series, siteEpisodes: List<Episode>) = withContext(Dispatchers.IO) {
        if (series.isMovie) return@withContext
        try {
            val updated = when (val builtin = series.builtin) {
                null -> addedShowDates(series, siteEpisodes)
                else -> builtinDates(builtin, series.tvmazeId ?: return@withContext)
            }
            if (updated.length() > 0 || series.builtin == null) store(series, updated)
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            Log.w("DragieCalendar", "Using saved release dates for ${series.key}", error)
        }
    }

    private fun tvmaze(id: Int): JSONArray = JSONArray(
        Jsoup.connect("https://api.tvmaze.com/shows/$id/episodes")
            .ignoreContentType(true).timeout(15_000).maxBodySize(1_500_000).execute().body()
    )

    private fun addedShowDates(series: Series, siteEpisodes: List<Episode>): JSONObject {
        val latest = mergeEpisodes(emptyList(), siteEpisodes).firstNotNullOfOrNull { episode ->
            val number = episode.number.toIntOrNull() ?: return@firstNotNullOfOrNull null
            if (episode.isPreview) return@firstNotNullOfOrNull null
            runCatching { LocalDate.parse(postingDate(episode.date)) }.getOrNull()?.let { number to it }
        }
        val aligned = series.tvmazeId?.let { id ->
            val entries = tvmaze(id)
            val tv = (0 until entries.length()).map { entries.getJSONObject(it) }
                .filter { it.optString("type", "regular") == "regular" }
                .map { item ->
                    TvEpisode(item.optInt("season"), if (item.isNull("number")) null else item.optInt("number"),
                        runCatching { LocalDate.parse(item.optString("airdate")) }.getOrNull())
                }
            alignReleaseDates(tv, latest, series.season)
        }.orEmpty()
        return JSONObject().apply { for ((number, date) in aligned) put(number.toString(), date.toString()) }
    }

    private fun builtinDates(series: Builtin, id: Int): JSONObject {
        val entries = tvmaze(id)
        val updated = JSONObject()
        val seasonLengths = mutableMapOf<Int, Int>()
        for (index in 0 until entries.length()) {
            val item = entries.getJSONObject(index)
            val season = item.optInt("season")
            val wanted = when (series) {
                Builtin.MARTIAL -> season == 7
                else -> season > 0 && item.optString("type", "regular") == "regular"
            }
            if (!wanted) continue
            if (item.isNull("number")) continue
            val inSeason = item.getInt("number")
            // TVmaze returns episodes in airing order and restarts numbering each season.
            val number = if (series != Builtin.MARTIAL) {
                seasonLengths[season] = maxOf(seasonLengths[season] ?: 0, inSeason)
                continuousNumber(seasonLengths, season, inSeason)
            } else inSeason
            var date = runCatching { LocalDate.parse(item.optString("airdate")) }.getOrNull() ?: continue
            // These shows have a one-day early-access release, as used by the streaming source.
            if ((series == Builtin.WALKER && number >= 3) || (series == Builtin.TIMESCAPE && number >= 12)) {
                date = date.minusDays(1)
            }
            updated.put(number.toString(), date.toString())
        }
        if (updated.length() == 0) return updated
        // Keep bundled dates TVmaze doesn't know about yet.
        if (series == Builtin.MARTIAL) {
            val known = bundled.optJSONObject(series.key) ?: JSONObject()
            for (number in known.keys()) if (!updated.has(number)) updated.put(number, known.getString(number))
        }
        // Keep individually checked historical early-access dates.
        if (series == Builtin.TIMESCAPE || series == Builtin.WALKER) {
            val history = bundled.getJSONObject(series.key)
            for (number in history.keys()) {
                if (number.toIntOrNull()?.let { it <= 48 && series == Builtin.TIMESCAPE || it <= 12 && series == Builtin.WALKER } == true) {
                    updated.put(number, history.getString(number))
                }
            }
        }
        return updated
    }
}

internal fun continuousNumber(lengths: Map<Int, Int>, season: Int, number: Int): Int =
    number + lengths.entries.sumOf { (previous, length) -> if (previous < season) length else 0 }

internal fun dateEpisode(episode: Episode, calendarDate: String): Episode {
    val date = calendarDate.ifBlank {
        if (episode.number.firstOrNull()?.isDigit() == true) postingDate(episode.date) else ""
    }
    return episode.copy(airDate = date)
}

private fun normalized(text: String) = text.lowercase(Locale.US).filter(Char::isLetterOrDigit)

/** Estimates belong in Upcoming only. They must never determine whether a video is released. */
internal fun upcomingDates(
    series: Series, calendar: Map<Int, LocalDate>, episodes: List<Episode>, today: LocalDate
): Map<Int, LocalDate> {
    val dates = calendar.toMutableMap()
    val latest = episodes.firstOrNull { it.number.toIntOrNull() != null && it.isReleased(today) } ?: return dates
    val number = latest.number.toInt()
    val released = latest.releaseDate ?: return dates
    dates[number] = released
    if (series.builtin == null && dates.values.none { it > today } && released >= today.minusDays(21)) {
        var next = released.plusDays(7)
        while (next < today) next = next.plusDays(7)
        dates.putIfAbsent(number + 1, next)
    }
    return dates
}

private val postingDateFormat = DateTimeFormatter.ofPattern("MMMM d, uuuu", Locale.US)

/** Converts a source posting date such as "November 29, 2026" to ISO format, or "" if unreadable. */
internal fun postingDate(text: String): String =
    runCatching { LocalDate.parse(text.trim(), postingDateFormat).toString() }.getOrDefault("")

/** Movie pages list full films or named parts, with no TV episode calendar to match against. */
internal fun movieReleaseDates(episodes: List<Episode>): List<Episode> = episodes.map {
    it.copy(airDate = postingDate(it.date))
}

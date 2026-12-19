package org.dragie.donghua

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

data class Episode(val number: String, val title: String, val url: String, val date: String, val airDate: String = "", val confirmedPreview: Boolean = false) {
    val label get() = Regex("""^(?:pt|part)\s*[-–:]?\s*(\d+)$""", RegexOption.IGNORE_CASE)
        .matchEntire(number)?.let { "Part ${it.groupValues[1].toInt()}" }
        ?: if (number.firstOrNull()?.isDigit() == true) "Episode $number" else number
    val releaseDate: LocalDate? get() = runCatching { LocalDate.parse(airDate) }.getOrNull()
    val released get() = releaseDate?.format(displayDate) ?: "Release date unconfirmed"
    val isPreview get() = confirmedPreview || Regex("""\b(pv|preview|trailer)\b""", RegexOption.IGNORE_CASE)
        .containsMatchIn("$number $title")

    fun isReleased(today: LocalDate = LocalDate.now()): Boolean =
        !isPreview && releaseDate?.let { it <= today } == true

    companion object {
        private val displayDate = DateTimeFormatter.ofPattern("MMM d, uuuu", Locale.US)
    }
}

internal fun List<Episode>.latestReleased(today: LocalDate = LocalDate.now()): Episode? =
    firstOrNull { it.isReleased(today) }

data class WatchProgress(val position: Long, val duration: Long, val updated: Long) {
    val finished get() = duration >= 60_000 && position >= duration - minOf(duration / 10, 90_000)
    val fraction get() = if (duration > 0) (position.toFloat() / duration).coerceIn(0f, 1f) else 0f
}

private fun JSONArray.episodes() = (0 until length()).map { index ->
    val item = getJSONObject(index)
    Episode(item.getString("number"), item.getString("title"), item.getString("url"), item.optString("date"), item.optString("airDate"), item.optBoolean("confirmedPreview"))
}

private fun List<Episode>.encode() = JSONArray().apply {
    for (episode in this@encode) put(JSONObject().apply {
        put("number", episode.number)
        put("title", episode.title)
        put("url", episode.url)
        put("date", episode.date)
        put("airDate", episode.airDate)
        put("confirmedPreview", episode.confirmedPreview)
    })
}.toString()

class Library(context: Context) {
    private val assets = context.applicationContext.assets
    private val prefs = context.getSharedPreferences("library", Context.MODE_PRIVATE)
    private val settings = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    val calendar = ReleaseCalendar(context)

    private val progressPrefs: SharedPreferences =
        context.getSharedPreferences("watch_progress", Context.MODE_PRIVATE)

    /** Episodes saved from a previous source site, by series and number, so progress can follow them. */
    private val legacy = mutableMapOf<String, Map<String, String>>()

    /** The user's shows in display order; the bundled shows until the list is first changed. */
    fun shows(): List<Series> {
        val raw = prefs.getString("shows", null) ?: return Builtin.defaults
        return runCatching {
            val array = JSONArray(raw)
            (0 until array.length()).map { Series.fromJson(array.getJSONObject(it)) }
                // Starter shows use the definitions in the app, which may have been updated, plus their saved artwork.
                .map { saved -> saved.builtin?.series?.withArt(saved.posterUrl, saved.backdropUrl) ?: saved }
                .distinctBy { it.key }
        }.getOrDefault(Builtin.defaults)
    }

    fun saveShows(shows: List<Series>) {
        prefs.edit().putString("shows", JSONArray().apply { shows.forEach { put(it.toJson()) } }.toString()).apply()
    }

    val initialShows = shows()

    val initialEpisodes = initialShows.associateWith(::loadEpisodes)

    /** Saved episodes for a show, merged with the list bundled in the app for the built-in shows. */
    fun loadEpisodes(series: Series): List<Episode> {
        val bundled = if (series.builtin == null) emptyList() else runCatching {
            assets.open("${series.key}.json").bufferedReader().use { JSONArray(it.readText()).episodes() }
        }.getOrDefault(emptyList())
        val stored = runCatching { JSONArray(prefs.getString(series.key, null)).episodes() }.getOrDefault(emptyList())
        val (saved, old) = stored.partition { it.url.hasHost(CatalogSource.SITE_HOST) }
        legacy[series.key] = old.associate { cleanNumber(it.number) to it.url }
        val episodes = mergeEpisodes(bundled, saved)
        migrateProgress(series, episodes)
        return calendar.apply(series, episodes, fromCache = true)
    }

    /** Copies watch progress from an old-site episode to the current-site episode with the same number. */
    fun migrateProgress(series: Series, episodes: List<Episode>): Boolean {
        val old = legacy[series.key].orEmpty()
        if (old.isEmpty()) return false
        val editor = progressPrefs.edit()
        var changed = false
        for (episode in episodes) {
            val from = old[episode.number] ?: continue
            val value = progressPrefs.getString(from, null) ?: continue
            if (progressPrefs.contains(episode.url)) continue
            editor.putString(episode.url, value)
            changed = true
        }
        if (changed) editor.apply()
        return changed
    }

    val releaseDates get() = calendar.snapshot(initialShows)

    val lastChecked = initialShows.associateWith { prefs.getLong("${it.key}_checked", 0) }

    // Existing installs already have saved check times; reuse those on the first upgrade.
    val lastRefreshAttemptAt: Long
        get() = settings.getLong("catalog_refresh_attempt_at", lastChecked.values.minOrNull() ?: 0L)

    fun recordRefreshAttempt(at: Long) {
        settings.edit().putLong("catalog_refresh_attempt_at", at).apply()
    }

    fun save(series: Series, episodes: List<Episode>, checkedAt: Long) {
        prefs.edit().putString(series.key, episodes.encode())
            .putLong("${series.key}_checked", checkedAt).apply()
    }

    /** Drops a removed show's saved episodes and dates. Watch progress stays, in case it is added again. */
    fun forget(series: Series) {
        prefs.edit().remove(series.key).remove("${series.key}_checked").apply()
        calendar.forget(series)
    }

    fun progress(): Map<String, WatchProgress> = progressPrefs.all.mapNotNull { (key, value) ->
        runCatching {
            val json = JSONObject(value as String)
            key to WatchProgress(json.getLong("p"), json.getLong("d"), json.getLong("t"))
        }.getOrNull()
    }.toMap()

    fun save(episode: Episode, progress: WatchProgress) {
        val json = JSONObject().put("p", progress.position).put("d", progress.duration).put("t", progress.updated)
        progressPrefs.edit().putString(episode.url, json.toString()).apply()
    }

    fun preferredServer(): String? = settings.getString("server", null)

    fun remember(server: Server) {
        settings.edit().putString("server", server.label + " · " + server.host).apply()
    }
}

enum class AddState { Adding, Failed }

data class Catalog(
    val shows: List<Series>,
    val episodes: Map<Series, List<Episode>>,
    val progress: Map<String, WatchProgress>,
    val refreshing: Boolean = false,
    val failedSeries: Set<Series> = emptySet(),
    val lastChecked: Map<Series, Long> = emptyMap(),
    val releaseDates: Map<Series, Map<Int, LocalDate>> = emptyMap(),
    /** Search results being added, by show slug. */
    val adding: Map<String, AddState> = emptyMap(),
    val restrictedAddition: ShowResult? = null,
    /** Bumped when a show's details change, since shows compare equal by key alone. */
    val revision: Int = 0
)

class CatalogModel(val library: Library, val source: CatalogSource) : ViewModel() {
    private val mutable = MutableStateFlow(Catalog(
        library.initialShows, library.initialEpisodes, library.progress(),
        lastChecked = library.lastChecked, releaseDates = library.releaseDates
    ))
    val catalog = mutable.asStateFlow()
    init {
        // The ViewModel survives resumes and configuration changes. Only a new session checks this gate.
        if (isLaunchRefreshDue(library.lastRefreshAttemptAt, System.currentTimeMillis())) refresh()
    }

    fun refresh() {
        if (mutable.value.refreshing) return
        // Persist attempts as well as successes so failures cannot create an automatic retry loop.
        library.recordRefreshAttempt(System.currentTimeMillis())
        mutable.update { it.copy(refreshing = true) }
        viewModelScope.launch {
            try {
                supervisorScope {
                    mutable.value.shows.forEach { series -> launch { refreshShow(series) } }
                }
            } finally {
                mutable.update { it.copy(refreshing = false) }
            }
        }
    }

    private suspend fun refreshShow(initial: Series) {
        var series = initial
        try {
            if (series.builtin == null && series.contentType == null) {
                try {
                    series = series.withType(source.contentType(series))
                    replaceShow(series)
                } catch (error: Exception) {
                    if (error is CancellationException) throw error
                    Log.w("DragieCatalog", "Content type lookup failed for ${series.key}", error)
                }
            }
            if (!series.isMovie && series.builtin == null && !series.tvmazeChecked) {
                series = findTvmaze(series)
            }
            if (series.posterUrl == null) series = findArtwork(series)
            val received = source.episodes(series, mutable.value.episodes[series].orEmpty())
            val episodes = mergeEpisodes(mutable.value.episodes[series].orEmpty(), received)
            if (series !in mutable.value.shows) return
            val checkedAt = System.currentTimeMillis()
            library.save(series, episodes, checkedAt)
            val migrated = library.migrateProgress(series, episodes)
            val dates = source.releaseDates(series)
            mutable.update {
                if (series !in it.shows) it else it.copy(
                    progress = if (migrated) it.progress + library.progress() else it.progress,
                    episodes = it.episodes + (series to episodes),
                    failedSeries = it.failedSeries - series,
                    lastChecked = it.lastChecked + (series to checkedAt),
                    releaseDates = it.releaseDates + (series to dates)
                )
            }
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            Log.w("DragieCatalog", "Could not refresh ${series.key}", error)
            mutable.update { if (series !in it.shows) it else it.copy(failedSeries = it.failedSeries + series) }
        }
    }

    /** Looks the show up on TVmaze for air dates and remembers the answer, even when there is no match. */
    private suspend fun findTvmaze(series: Series): Series {
        val found = try {
            series.withTvmaze(library.calendar.match(series))
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            Log.w("DragieCatalog", "TVmaze lookup failed for ${series.key}", error)
            return series
        }
        replaceShow(found)
        return found
    }

    /** Reads the show's poster and banner links from its page on the site. */
    private suspend fun findArtwork(series: Series): Series {
        val (poster, backdrop) = try {
            source.artwork(series.slug)
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            Log.w("DragieCatalog", "Artwork lookup failed for ${series.key}", error)
            return series
        }
        if (poster == null && backdrop == null) return series
        val found = series.withArt(poster ?: backdrop, backdrop ?: poster)
        replaceShow(found)
        return found
    }

    private fun replaceShow(series: Series) {
        // Shows are equal by key, so the new copy looks "equal" to the old one: maps would keep the old key
        // object and the state flow would drop the update. Rebuild the maps and bump the revision.
        fun Series.updated() = if (this == series) series else this
        mutable.update { catalog ->
            if (series !in catalog.shows) catalog
            else catalog.copy(
                shows = catalog.shows.map { it.updated() },
                episodes = catalog.episodes.entries.associate { (show, value) -> show.updated() to value },
                releaseDates = catalog.releaseDates.entries.associate { (show, value) -> show.updated() to value },
                lastChecked = catalog.lastChecked.entries.associate { (show, value) -> show.updated() to value },
                failedSeries = catalog.failedSeries.map { it.updated() }.toSet(),
                revision = catalog.revision + 1
            )
        }
        library.saveShows(mutable.value.shows)
    }

    fun add(result: ShowResult) {
        val current = mutable.value
        if (current.adding[result.slug] == AddState.Adding || current.shows.any { it.slug == result.slug }) return
        mutable.update { it.copy(adding = it.adding + (result.slug to AddState.Adding)) }
        viewModelScope.launch {
            val series = try {
                source.details(result)
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                if (error is PremiumAccessRequired) {
                    mutable.update { it.copy(adding = it.adding - result.slug, restrictedAddition = result) }
                    return@launch
                }
                Log.w("DragieCatalog", "Could not add ${result.slug}", error)
                mutable.update { it.copy(adding = it.adding + (result.slug to AddState.Failed)) }
                return@launch
            }
            val episodes = library.loadEpisodes(series)
            mutable.update {
                if (series in it.shows) it.copy(adding = it.adding - result.slug) else it.copy(
                    shows = it.shows + series,
                    episodes = it.episodes + (series to episodes),
                    releaseDates = it.releaseDates + (series to library.calendar.snapshot(series)),
                    adding = it.adding - result.slug
                )
            }
            library.saveShows(mutable.value.shows)
            refreshShow(series)
        }
    }

    fun dismissRestrictedAddition() {
        mutable.update { it.copy(restrictedAddition = null) }
    }

    fun remove(series: Series) {
        mutable.update {
            it.copy(
                shows = it.shows - series,
                episodes = it.episodes - series,
                failedSeries = it.failedSeries - series,
                lastChecked = it.lastChecked - series,
                releaseDates = it.releaseDates - series
            )
        }
        library.saveShows(mutable.value.shows)
        library.forget(series)
    }

    fun save(episode: Episode, position: Long, duration: Long) {
        if (position < 1_000 || duration <= 0) return
        if (mutable.value.progress[episode.url]?.let { it.position == position && it.duration == duration } == true) return
        val progress = WatchProgress(position.coerceAtMost(duration), duration, System.currentTimeMillis())
        library.save(episode, progress)
        mutable.update { it.copy(progress = it.progress + (episode.url to progress)) }
    }
}

internal fun mergeEpisodes(saved: List<Episode>, received: List<Episode>): List<Episode> {
    val byUrl = saved.associateByTo(linkedMapOf()) { it.url }
    for (episode in received) byUrl[episode.url] = episode
    return byUrl.values.sortedWith(
        compareByDescending<Episode> {
            Regex("""\d+(?:\.\d+)?""").find(it.number)?.value?.toDoubleOrNull() ?: -1.0
        }.thenByDescending { it.releaseDate ?: LocalDate.MIN }
    )
}

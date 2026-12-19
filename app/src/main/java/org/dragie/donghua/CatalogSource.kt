package org.dragie.donghua

import android.net.Uri
import android.util.Base64
import android.util.Log
import androidx.media3.common.MimeTypes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import java.io.IOException
import java.net.URI
import java.util.Locale
import java.time.LocalDate

data class Server(val label: String, val url: String) {
    val userAgent get() = if (host == "Dailymotion") CatalogSource.DESKTOP_USER_AGENT else CatalogSource.USER_AGENT

    val host: String get() = when {
        url.hasHost("dailymotion.com") -> "Dailymotion"
        url.hasHost("rumble.com") -> "Rumble"
        url.hasHost("ok.ru") || url.hasHost("odnoklassniki.ru") -> "OK.ru"
        url.hasHost("streamplay.co.in") -> "StreamPlay"
        else -> Uri.parse(url).host.orEmpty().removePrefix("www.")
    }
}

data class Captions(val url: String, val label: String, val language: String? = null)
data class VideoSource(
    val url: String,
    val mime: String?,
    val captions: List<Captions> = emptyList(),
    val audioUrl: String? = null,
    val preview: Boolean = false,
    /** Other links to the same stream, tried in order if the host refuses the main one. */
    val alternates: List<String> = emptyList()
)

internal class PremiumAccessRequired : IOException("This title requires premium access on the source website.")

class CatalogSource(private val calendar: ReleaseCalendar) {
    suspend fun episodes(series: Series, known: List<Episode> = emptyList()): List<Episode> = withContext(Dispatchers.IO) {
        val page = freshPage(series.url)
        val listed = listedEpisodes(page, series.isMovie)
        // The series page's episode list is a cache that is sometimes empty for new seasons.
        // Every episode page also carries the full list, so fall back to one of those.
        val episodes = listed.ifEmpty { sideList(series, known) }
            .ifEmpty { throw IOException("The episode list is unavailable.") }
        calendar.refresh(series, episodes)
        val dated = calendar.apply(series, episodes)
        verifyLatest(dated, known, calendar.snapshot(series), series.isMovie, check = ::checkPlayer)
    }

    private suspend fun checkPlayer(candidate: Episode): PlayerStatus {
        var previewFound = false
        try {
            val watchPage = freshPage(candidate.url)
            requirePublicPage(watchPage)
            val status = playerStatus(watchPage)
            if (status != PlayerStatus.UNKNOWN) return status
            for (server in servers(candidate, watchPage)) {
                val video = try { resolve(server, candidate) } catch (error: Exception) {
                    if (error is kotlinx.coroutines.CancellationException) throw error
                    null
                } ?: continue
                if (!video.preview) return PlayerStatus.FULL
                previewFound = true
            }
        } catch (error: Exception) {
            if (error is kotlinx.coroutines.CancellationException) throw error
        }
        return if (previewFound) PlayerStatus.PREVIEW else PlayerStatus.UNKNOWN
    }

    fun releaseDates(series: Series) = calendar.snapshot(series)

    /** Searches the site's title pages (series and movies), excluding individual posts. */
    suspend fun search(query: String): List<ShowResult> = withContext(Dispatchers.IO) {
        val page = connection("$ROOT/", "$ROOT/").data("s", query.trim()).timeout(20_000).get()
        page.select(".listupd article.bs").mapNotNull { card ->
            val link = card.selectFirst("a[href*=/anime/]") ?: return@mapNotNull null
            val url = link.absUrl("href")
            val slug = Uri.parse(url).pathSegments.let { it.getOrNull(it.indexOf("anime") + 1) } ?: return@mapNotNull null
            val title = link.attr("title").ifBlank { card.selectFirst(".tt, h2")?.text().orEmpty() }.trim()
            if (title.isBlank() || !url.hasHost(SITE_HOST)) return@mapNotNull null
            val image = card.selectFirst("img")
            val poster = (image?.absUrl("src")?.ifBlank { null } ?: image?.absUrl("data-src"))?.ifBlank { null }
            ShowResult(url, slug, title, poster?.let(::secureUrl),
                card.selectFirst(".typez")?.text().orEmpty(), card.selectFirst(".epx")?.text().orEmpty())
        }.distinctBy { it.slug }
    }

    /** The poster and banner image links on a show's page. */
    suspend fun artwork(slug: String): Pair<String?, String?> = withContext(Dispatchers.IO) {
        artwork(freshPage("$ROOT/anime/$slug/"))
    }

    private fun artwork(page: Document): Pair<String?, String?> {
        fun image(selector: String) = page.selectFirst(selector)
            ?.let { it.absUrl("src").ifBlank { it.absUrl("data-src") } }?.ifBlank { null }
            // The site serves posters through a resizing proxy; ask for the full-size image.
            ?.replace(Regex("""\?resize=[\d,]+$"""), "")
            ?.let(::secureUrl)
        return image(".thumb img") to image(".bigcover img, .bigcover .ime img")
    }

    suspend fun contentType(series: Series): ContentType = withContext(Dispatchers.IO) {
        pageContentType(freshPage(series.url))
    }

    /** Reads a show's page and builds the record the app keeps for it. */
    suspend fun details(result: ShowResult): Series = withContext(Dispatchers.IO) {
        val page = freshPage("$ROOT/anime/${result.slug}/")
        requirePublicTitle(page, ::freshPage)
        Builtin.bySlug(result.slug)?.let { return@withContext it.series }
        val parsed = parseShowTitle(page.selectFirst("h1.entry-title")?.text()?.ifBlank { null } ?: result.title)
        val original = parsed.original.ifBlank {
            page.selectFirst("span.alter")?.text().orEmpty().split(',').firstOrNull().orEmpty().trim()
        }
        val details = page.select(".spe span").map { it.text() }
        val year = parsed.year ?: details.firstOrNull { it.startsWith("Released", true) }
            ?.let { Regex("""\b(19|20)\d{2}\b""").find(it)?.value?.toIntOrNull() }
        val synopsis = page.select(".entry-content p").map { it.text().trim() }.filter { it.isNotEmpty() }
            .joinToString("\n\n").ifBlank { "No synopsis yet." }
        val (pagePoster, cover) = artwork(page)
        val poster = pagePoster ?: result.poster
        Series(
            key = "site-${result.slug}", slug = result.slug, title = parsed.title, originalTitle = original,
            year = year, genre = page.select(".genxed a").firstOrNull()?.text().orEmpty().ifBlank { "Donghua" },
            synopsis = synopsis, season = parsed.season,
            posterUrl = secureUrl(poster), backdropUrl = secureUrl(cover) ?: secureUrl(poster),
            contentType = pageContentType(page)
        )
    }

    private suspend fun sideList(series: Series, known: List<Episode>): List<Episode> {
        val candidates = known.map { it.url }.filter { it.hasHost(SITE_HOST) }.take(2).toMutableList()
        val prefix = series.episodeSlug
        if (prefix != null && series.searchQuery != null) runCatching {
            val results = connection("$ROOT/", "$ROOT/").data("s", series.searchQuery).timeout(20_000).get()
            results.select("a[href]").map { it.absUrl("href") }
                .firstOrNull { Uri.parse(it).path.orEmpty().trimStart('/').startsWith(prefix) }
        }.getOrNull()?.let { candidates.add(0, it) }
        for (url in candidates.distinct()) {
            val page = try { freshPage(url) } catch (error: IOException) { continue }
            val episodes = page.select(".episodelist li a[href]").mapNotNull { row ->
                val link = row.absUrl("href")
                if (!link.hasHost(SITE_HOST)) return@mapNotNull null
                if (prefix != null && !Uri.parse(link).path.orEmpty().trimStart('/').startsWith(prefix)) return@mapNotNull null
                // "Eps 1 - Title - November 29, 2026"
                val info = row.selectFirst(".playinfo span")?.text().orEmpty()
                val number = cleanNumber(Regex("""^Eps\s+([^\s-][^-]*?)\s+-""", RegexOption.IGNORE_CASE).find(info)
                    ?.groupValues?.get(1).orEmpty())
                if (number.isBlank()) return@mapNotNull null
                val title = row.selectFirst(".playinfo h3")?.text().orEmpty()
                Episode(number, title, link, info.substringAfterLast(" - ", "").trim())
            }.distinctBy { it.url }
            if (episodes.isNotEmpty()) return episodes
        }
        return emptyList()
    }

    private suspend fun freshPage(url: String): Document {
        try {
            return freshRequest(url)
        } catch (error: IOException) {
            delay(1_200)
            return freshRequest(url)
        }
    }

    private fun freshRequest(url: String): Document = connection(url, "$ROOT/")
        .data("_dragie_refresh", System.currentTimeMillis().toString())
        .header("Cache-Control", "no-cache, no-store, max-age=0")
        .header("Pragma", "no-cache")
        .timeout(25_000)
        .get()

    suspend fun servers(episode: Episode): List<Server> = withContext(Dispatchers.IO) {
        servers(episode, freshPage(episode.url))
    }

    private suspend fun servers(episode: Episode, page: Document): List<Server> {
        requirePublicPage(page)
        // Some pages repeat the mirror selector; duplicates are removed below.
        val options = page.select("select.mirror option[value]").mapNotNull { option ->
            val value = option.attr("value").trim()
            if (value.isEmpty()) return@mapNotNull null
            option.text().replace(Regex("""\s+"""), " ").trim().ifBlank { "Server" } to value
        }.distinct()
        val mirrors = coroutineScope {
            options.map { (label, value) ->
                async {
                    try { mirrorUrl(value, episode.url)?.let { Server(label, it) } } catch (error: IOException) {
                        Log.w("DragieServers", "Mirror '$label' could not be read", error)
                        null
                    }
                }
            }.awaitAll()
        }.filterNotNull().distinctBy { it.url.mirrorKey() to it.label }
        val default = page.selectFirst("#pembed")?.let(::embedUrl)
        val defaultServer = default?.takeUnless { url -> mirrors.any { it.url.mirrorKey() == url.mirrorKey() } }
            ?.let { listOf(Server("Default", it)) }.orEmpty()
        return (defaultServer + mirrors).ifEmpty { throw IOException("No servers are listed for this episode.") }
    }

    /**
     * A mirror option holds either base64 player markup, a direct embed link, or (on the current
     * site) a link to a sub-page of the episode whose player box contains that mirror's embed.
     */
    private fun mirrorUrl(value: String, episodeUrl: String): String? {
        if (value.hasHost(SITE_HOST) && value.contains("/v/")) {
            val page = connection(value, episodeUrl).timeout(20_000).get()
            return page.selectFirst("#pembed")?.let(::embedUrl)
        }
        val markup = runCatching { String(Base64.decode(value, Base64.DEFAULT), Charsets.UTF_8) }
            .getOrDefault(value)
        return embedUrl(Jsoup.parseBodyFragment(markup, episodeUrl))
            ?: secureUrl(value.takeIf { it.startsWith("http://") || it.startsWith("https://") || it.startsWith("//") })
    }

    private fun embedUrl(root: org.jsoup.nodes.Element): String? {
        val element = root.selectFirst("iframe[src], iframe[data-src], iframe[data-lazy-src], video[src], source[src]")
        if (element != null) {
            val raw = listOf("src", "data-src", "data-lazy-src").map { element.absUrl(it) }.firstOrNull { it.isNotBlank() }
            secureUrl(raw)?.let { return it }
        }
        // Dailymotion's script player: <meta itemprop="embedUrl"> or <script src=".../player/ID.js" data-video="...">.
        root.selectFirst("meta[itemprop=embedUrl][content]")?.absUrl("content")?.let(::secureUrl)?.let { return it }
        val script = root.selectFirst("script[src*=dailymotion.com/player/][data-video]") ?: return null
        val player = script.absUrl("src").substringBeforeLast(".js").substringAfterLast('/')
        val video = script.attr("data-video")
        if (!player.matches(Regex("[A-Za-z0-9]+")) || !video.matches(Regex("[A-Za-z0-9]+"))) return null
        return "https://geo.dailymotion.com/player/$player.html?video=$video"
    }

    suspend fun resolve(server: Server, episode: Episode): VideoSource? = withContext(Dispatchers.IO) {
        val url = server.url
        when {
            mime(url) != null -> VideoSource(url, mime(url))
            server.host == "Dailymotion" -> dailymotion(url, episode.url)
            server.host == "Rumble" -> rumble(url, episode.url)
            server.host == "OK.ru" -> ok(url, episode.url)
            server.host == "StreamPlay" -> streamPlay(url, episode.url)
            else -> publicVideo(url, episode.url)
        }
    }

    private fun dailymotion(url: String, referrer: String): VideoSource? {
        val uri = Uri.parse(url)
        val id = uri.getQueryParameter("video")
            ?: uri.lastPathSegment?.takeIf { uri.pathSegments.contains("video") }
            ?: return null
        if (!id.matches(Regex("[A-Za-z0-9]+"))) return null
        val stamp = System.currentTimeMillis().toString()
        val embedded = if (uri.host == "geo.dailymotion.com") runCatching {
            val html = connection(url, referrer).userAgent(DESKTOP_USER_AGENT)
                .data("t", stamp).execute().body()
            html.jsonObject("criticalMetadata")
        }.getOrNull() else null
        val metadata = JSONObject(connection("https://www.dailymotion.com/player/metadata/video/$id", url)
            .userAgent(DESKTOP_USER_AGENT).data("embedder", referrer).data("t", stamp).execute().body())
        if (metadata.optBoolean("protected_delivery") || metadata.optBoolean("is_password_protected")) return null
        val qualities = metadata.optJSONObject("qualities")
        val candidate = qualities?.optJSONArray("auto")?.objects()?.firstOrNull { https(it.optString("url")) }
        val primary = embedded?.optJSONObject("stream")?.optString("url")?.takeIf {
            https(it) && it.hasHost("dailymotion.com") && mime(it) != null
        } ?: candidate?.optString("url") ?: return null
        val captions = metadata.optJSONObject("subtitles")?.optJSONObject("data")
        val tracks = captions?.keys()?.asSequence()?.mapNotNull { lang ->
            val track = captions.optJSONObject(lang)
            val trackUrl = track?.optJSONArray("urls")?.optString(0).orEmpty()
            if (https(trackUrl)) Captions(trackUrl, track?.optString("label").orEmpty(), lang) else null
        }?.toList().orEmpty()
        val preview = previewTitle(metadata.optString("title")) || metadata.optDouble("duration", 1000.0) < 120
        // The player-page link and the metadata-API link are signed differently; Dailymotion
        // sometimes refuses one (403 E005) while accepting the other.
        val alternates = listOfNotNull(candidate?.optString("url")?.takeIf { https(it) && it != primary })
        return VideoSource(primary, mime(primary, candidate?.optString("type").orEmpty()), tracks,
            preview = preview, alternates = alternates)
    }

    private fun rumble(url: String, referrer: String): VideoSource? {
        val page = document(url, referrer)
        val id = Uri.parse(url).pathSegments.lastOrNull() ?: return null
        val pattern = Regex("""\[["']${Regex.escape(id)}["']\]\s*=\s*\{""")
        val config = page.select("script").asSequence().mapNotNull { script ->
            val code = script.data()
            pattern.find(code)?.let { code.substring(it.range.last + 1) }
        }.firstOrNull() ?: return null
        val formats = config.jsonObject("u") ?: return null
        val stream = listOf("hls", "tar", "mp4", "webm").firstNotNullOfOrNull { format ->
            formats.optJSONObject(format)?.optString("url")?.takeIf(::https)?.let { it to format }
        } ?: return null
        val captions = config.jsonObject("cc")
        val tracks = captions?.keys()?.asSequence()?.mapNotNull { lang ->
            val track = captions.optJSONObject(lang) ?: return@mapNotNull null
            val file = track.optString("path")
            if (https(file)) Captions(file, track.optString("language", lang), lang) else null
        }?.toList().orEmpty()
        val audio = formats.optJSONObject("audio")?.optString("url")?.takeIf(::https)
        val name = page.title().substringBeforeLast(" - Rumble").trim()
        val preview = previewTitle(name)
        return when (stream.second) {
            "hls", "tar" -> VideoSource(stream.first, MimeTypes.APPLICATION_M3U8, tracks, preview = preview)
            else -> VideoSource(stream.first, mime(stream.first, stream.second), tracks, audio, preview)
        }
    }

    private fun ok(url: String, referrer: String): VideoSource? {
        val options = document(url, referrer).selectFirst("[data-module=OKVideo][data-options]")?.attr("data-options")
            ?: return null
        val flash = JSONObject(options).optJSONObject("flashvars") ?: return null
        val metadata = flash.optJSONObject("metadata") ?: flash.optString("metadata").takeIf { it.isNotBlank() }
            ?.let(::JSONObject) ?: return null
        val hls = metadata.optString("hlsManifestUrl")
        if (https(hls)) return VideoSource(okCdnUrl(hls), MimeTypes.APPLICATION_M3U8)
        val progressive = metadata.optJSONArray("videos")?.objects()?.lastOrNull { https(it.optString("url")) }
        return progressive?.optString("url")?.let { VideoSource(okCdnUrl(it), MimeTypes.VIDEO_MP4) }
    }

    /**
     * Some networks hang the TLS handshake to OK.ru's video CDN, so the stream loads forever,
     * while plain HTTP to the same server works. The stream is public and its links are signed,
     * so fetch it over HTTP on those CDN hosts (allowed in network_security_config.xml).
     */
    private fun okCdnUrl(url: String): String =
        if (OK_CDN_HOSTS.any { url.hasHost(it) }) url.replaceFirst(Regex("^https://", RegexOption.IGNORE_CASE), "http://")
        else url

    private fun streamPlay(url: String, referrer: String): VideoSource? {
        val page = document(url, referrer)
        val token = Regex("""window\.kaken\s*=\s*["']([^"']+)["']""").find(page.html())?.groupValues?.get(1)
            ?: return null
        val origin = URI(url).let { "${it.scheme}://${it.authority}" }
        val metadata = JSONObject(connection("$origin/api/", url)
            .header("Origin", origin)
            .header("X-Alt-Referer", referrer)
            .header("X-Requested-With", "XMLHttpRequest")
            .header("Content-Type", "text/plain")
            .method(org.jsoup.Connection.Method.POST).requestBody(token).execute().body())
        val sources = metadata.optJSONArray("sources")?.objects().orEmpty()
        val stream = sources.firstOrNull { https(it.optString("file")) } ?: return null
        val captions = metadata.optJSONArray("tracks")?.objects()?.mapNotNull { track ->
            val file = track.optString("file")
            val label = track.optString("label")
            if (https(file) && label.isNotBlank() && track.optString("kind") != "thumbnails") {
                Captions(file, label, Locale.getISOLanguages().firstOrNull {
                    Locale.forLanguageTag(it).getDisplayLanguage(Locale.ENGLISH).equals(label, true)
                })
            } else null
        }.orEmpty()
        return VideoSource(stream.getString("file"), mime(stream.getString("file"), stream.optString("type")), captions)
    }

    private fun publicVideo(url: String, referrer: String): VideoSource? {
        val page = document(url, referrer)
        val media = page.select("video[src], video source[src], meta[property=og:video:url], meta[property=og:video:secure_url]")
            .map { element -> element.absUrl(if (element.tagName() == "meta") "content" else "src") }
        media.firstOrNull { https(it) && mime(it) != null }?.let { return VideoSource(it, mime(it)) }

        val scripts = page.select("script").map { unpack(it.data()) }
        val stream = scripts.firstNotNullOfOrNull { code ->
            val links = code.substringAfter("var links=", "").takeIf { it.startsWith("{") }
                ?.let { runCatching { JSONTokener(it).nextValue() as? JSONObject }.getOrNull() }
            listOf("hls4", "hls3", "hls2").firstNotNullOfOrNull { key ->
                links?.optString(key)?.takeIf { https(it) && mime(it) != null }
            } ?: Regex("""(?:file|src)\s*:\s*["'](https://[^"']+)["']""").findAll(code)
                .map { it.groupValues[1] }.firstOrNull { mime(it) != null && https(it) }
        } ?: return null
        val tracks = scripts.flatMap { code ->
            Regex("""\{\s*file:\s*["'](https://[^"']+\.vtt[^"']*)["'],\s*label:\s*["']([^"']+)["'],\s*kind:\s*["']captions["']""")
                .findAll(code).mapNotNull {
                    val file = it.groupValues[1]
                    if (https(file)) Captions(file, it.groupValues[2]) else null
                }.toList()
        }.distinctBy { it.url }
        return VideoSource(stream, mime(stream), tracks)
    }

    // Some mirrors publish their player configuration as a dictionary-packed script.
    // Decode its strings without executing the provider's JavaScript.
    private fun unpack(script: String): String {
        val packed = Regex("""return p\}\('((?:\\.|[^'\\])*)',(\d+),\d+,'((?:\\.|[^'\\])*)'\.split""")
            .find(script) ?: return script
        val base = packed.groupValues[2].toIntOrNull()?.takeIf { it in 2..36 } ?: return script
        val words = packed.groupValues[3].split('|')
        return Regex("""\b[0-9a-z]+\b""").replace(packed.groupValues[1]) { word ->
            val index = word.value.toIntOrNull(base)
            index?.let { words.getOrNull(it)?.takeIf(String::isNotEmpty) } ?: word.value
        }.replace("\\/", "/")
    }

    private fun document(url: String, referrer: String = "$ROOT/"): Document = connection(url, referrer).get()

    private fun connection(url: String, referrer: String) = Jsoup.connect(url)
        .userAgent(USER_AGENT).referrer(referrer).timeout(9_000).maxBodySize(3_000_000)
        .header("Cache-Control", "no-cache").ignoreContentType(true)

    companion object {
        const val SITE_HOST = "luciferdonghua.in"
        private val OK_CDN_HOSTS = listOf("vkuser.net", "okcdn.ru", "mycdn.me")
        const val ROOT = "https://$SITE_HOST"
        const val USER_AGENT = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/132.0.0.0 Mobile Safari/537.36"
        const val DESKTOP_USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/142.0.0.0 Safari/537.36"
    }
}

internal enum class PlayerStatus { FULL, PREVIEW, UNKNOWN }

internal fun playerStatus(page: Document): PlayerStatus {
    val player = page.getElementById("pembed") ?: return PlayerStatus.UNKNOWN
    val name = player.selectFirst("meta[itemprop=name]")?.attr("content").orEmpty()
    if (previewTitle(name)) return PlayerStatus.PREVIEW
    val raw = player.selectFirst("meta[itemprop=duration]")?.attr("content") ?: return PlayerStatus.UNKNOWN
    // The site also emits P1023S, omitting the T required by ISO 8601.
    val duration = raw.replace(Regex("""^P(?=\d+(?:\.\d+)?S$)"""), "PT")
    val seconds = runCatching { java.time.Duration.parse(duration).seconds }.getOrNull() ?: return PlayerStatus.UNKNOWN
    return when {
        seconds in 1L until 120L -> PlayerStatus.PREVIEW
        seconds >= 120L && player.selectFirst("meta[itemprop=embedUrl][content], iframe[src], video[src]") != null -> PlayerStatus.FULL
        else -> PlayerStatus.UNKNOWN
    }
}

/** The newest numbered listing may be a preview even if the site sorts it below the last release. */
internal suspend fun verifyLatest(
    dated: List<Episode>, known: List<Episode>, calendar: Map<Int, LocalDate>, movie: Boolean, today: LocalDate = LocalDate.now(),
    check: suspend (Episode) -> PlayerStatus
): List<Episode> {
    val previous = known.associateBy { it.url }
    var checkingLatest = true
    return mergeEpisodes(emptyList(), dated).map { entry ->
        val saved = previous[entry.url]
        when {
            // A pre-release page must be checked again when its date arrives.
            entry.releaseDate?.isAfter(today) == true -> entry.copy(confirmedPreview = true)
            !entry.isReleased(today) -> entry
            !checkingLatest && saved?.confirmedPreview != true -> entry
            else -> {
                val checked = when (check(entry)) {
                    PlayerStatus.FULL -> entry
                    PlayerStatus.PREVIEW -> entry.copy(confirmedPreview = true)
                    PlayerStatus.UNKNOWN -> when {
                        saved?.confirmedPreview == true -> entry.copy(confirmedPreview = true)
                        saved?.isReleased(today) == true || movie || calendar.containsKey(entry.number.toIntOrNull()) -> entry
                        else -> entry.copy(airDate = "")
                    }
                }
                if (checked.isReleased(today) || checked.airDate.isBlank()) checkingLatest = false
                checked
            }
        }
    }
}

internal fun listedEpisodes(page: Document, movie: Boolean): List<Episode> {
    val rows = page.select(".eplister li a[href]")
    return rows.mapNotNull { row ->
        val raw = cleanNumber(row.selectFirst(".epl-num")?.text().orEmpty())
        val number = when {
            movie && (raw.isBlank() || raw.equals("Movie", true) || raw.equals("Full movie", true)) -> "Full movie"
            movie && rows.size == 1 && raw.all(Char::isDigit) -> "Full movie"
            movie && raw.all(Char::isDigit) -> "PT-$raw"
            else -> raw
        }
        val url = row.absUrl("href")
        val host = runCatching { URI(url).host }.getOrNull()
        if (number.isBlank() || !host.equals(CatalogSource.SITE_HOST, true)) return@mapNotNull null
        Episode(number, row.selectFirst(".epl-title")?.text().orEmpty(), url,
            row.selectFirst(".epl-date")?.text().orEmpty())
    }.distinctBy { it.url }
}

internal fun pageContentType(page: Document): ContentType {
    val type = page.select(".spe span").firstOrNull {
        it.selectFirst("b")?.text()?.trim()?.equals("Type:", true) == true
    }?.text()?.substringAfter(':')?.trim()
    return if (type.equals("Movie", true)) ContentType.MOVIE else ContentType.SERIES
}

internal fun requirePublicPage(page: Document) {
    if (page.getElementById("luciferGate") != null) throw PremiumAccessRequired()
}

/** A title's information page may be public while its watch pages are premium-only. */
internal suspend fun requirePublicTitle(page: Document, load: suspend (String) -> Document) {
    requirePublicPage(page)
    val movie = pageContentType(page) == ContentType.MOVIE
    val entries = listedEpisodes(page, movie).filterNot { it.isPreview }
    val links = if (entries.isNotEmpty()) {
        // Check every movie part; for a series check the current and first available episodes.
        (if (movie) entries else listOf(entries.first(), entries.last())).map { it.url }
    } else {
        page.select(".lastend a[href]").map { it.absUrl("href") }.filter { link ->
            runCatching { URI(link).let { it.host == CatalogSource.SITE_HOST && !it.path.startsWith("/anime/") } }
                .getOrDefault(false)
        }
    }
    coroutineScope {
        links.distinct().map { link -> async { requirePublicPage(load(link)) } }.awaitAll()
    }
}

private fun previewTitle(title: String): Boolean = Regex("""\b(pv|preview|trailer)\b""", RegexOption.IGNORE_CASE).containsMatchIn(title)

private fun JSONArray.objects(): List<JSONObject> = (0 until length()).mapNotNull(::optJSONObject)

private fun String.jsonObject(key: String): JSONObject? {
    val match = Regex(""""$key"\s*:\s*(\{)""").find(this) ?: return null
    return runCatching { JSONTokener(substring(match.range.last)).nextValue() as? JSONObject }.getOrNull()
}

fun https(url: String): Boolean = runCatching {
    val uri = URI(url)
    uri.scheme.equals("https", true) && !uri.host.isNullOrBlank() && uri.userInfo == null
}.getOrDefault(false)

/**
 * The site writes episode numbers like "03 [4K]" or "77 [4K] Battle of Gods [PT-3]".
 * Drop bracketed quality tags (keeping preview markers) and leading zeros so numbers match the calendar.
 */
internal fun cleanNumber(raw: String): String {
    val previewTag = Regex("""\[([^\]]*)]""").findAll(raw).any { previewTitle(it.groupValues[1]) }
    val text = raw.replace(Regex("""\[[^\]]*]"""), " ").replace(Regex("""\s+"""), " ").trim()
        .replace(Regex("""(?<!\d)0+(?=\d)"""), "")
    return if (previewTag && !previewTitle(text)) "$text PV".trim() else text
}

/**
 * Mirrors are sometimes posted as http:// or protocol-relative links. Android blocks cleartext
 * traffic, and every host the source uses also serves https, so upgrade instead of dropping them.
 */
internal fun secureUrl(url: String?): String? {
    val trimmed = url?.trim().orEmpty()
    val upgraded = when {
        trimmed.startsWith("//") -> "https:$trimmed"
        trimmed.startsWith("http://", ignoreCase = true) -> "https://" + trimmed.substring(7)
        else -> trimmed
    }
    return upgraded.takeIf(::https)
}

/** Identity of an embed for de-duplication: host, path and video id, ignoring player cosmetics. */
private fun String.mirrorKey(): String = runCatching {
    val uri = URI(this)
    val video = uri.rawQuery.orEmpty().split('&').firstOrNull { it.startsWith("video=") }.orEmpty()
    uri.host.lowercase(Locale.ROOT).removePrefix("www.") + uri.path.trimEnd('/') + "?" + video
}.getOrDefault(this)

fun String.hasHost(domain: String): Boolean {
    val host = Uri.parse(this).host?.lowercase(Locale.ROOT).orEmpty()
    return host == domain || host.endsWith(".$domain")
}

private fun mime(url: String, type: String = ""): String? {
    val path = Uri.parse(url).path.orEmpty().lowercase(Locale.ROOT)
    return when {
        path.endsWith(".m3u8") || type.equals("hls", true) || type.contains("mpegurl", true) -> MimeTypes.APPLICATION_M3U8
        path.endsWith(".mpd") || type.equals("mpd", true) || type.contains("dash", true) -> MimeTypes.APPLICATION_MPD
        path.endsWith(".mp4") || type.equals("mp4", true) || type == "video/mp4" -> MimeTypes.VIDEO_MP4
        path.endsWith(".webm") || type.equals("webm", true) -> MimeTypes.VIDEO_WEBM
        else -> null
    }
}

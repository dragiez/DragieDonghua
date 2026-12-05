package org.dragie.donghua

import androidx.activity.compose.BackHandler
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

internal enum class HomeTab(val mark: Mark) {
    Collection(Mark.Collection), Upcoming(Mark.Calendar), History(Mark.History)
}

private data class WatchedEpisode(val series: Series, val episode: Episode, val progress: WatchProgress)

@Composable
internal fun HomeScreen(
    catalog: Catalog,
    tab: HomeTab,
    setTab: (HomeTab) -> Unit,
    refresh: () -> Unit,
    add: () -> Unit,
    remove: (Series) -> Unit,
    open: (Series, Episode?) -> Unit
) {
    var featuredIndex by rememberSaveable { mutableIntStateOf(0) }
    var expandedSeries by rememberSaveable { mutableStateOf<String?>(null) }
    var removing by remember { mutableStateOf<Series?>(null) }
    val shows = catalog.shows
    val featured = shows.getOrNull(featuredIndex.coerceIn(0, maxOf(shows.lastIndex, 0)))
    val watched = remember(catalog.episodes, catalog.progress, catalog.revision) {
        catalog.episodes.flatMap { (series, episodes) ->
            episodes.filter { it.isReleased() }.mapNotNull { episode ->
                catalog.progress[episode.url]?.let { WatchedEpisode(series, episode, it) }
            }
        }.sortedByDescending { it.progress.updated }
    }
    val resume = watched.firstOrNull { !it.progress.finished && it.episode.isReleased() }
    BackHandler(tab != HomeTab.Collection) {
        if (tab == HomeTab.History && expandedSeries != null) expandedSeries = null
        else setTab(HomeTab.Collection)
    }

    Column(Modifier.fillMaxSize().statusBarsPadding().windowInsetsPadding(
        WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)
    )) {
        Row(Modifier.fillMaxWidth().height(61.dp).padding(start = 19.dp, end = 13.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Image(painterResource(R.drawable.dragie_icon), null, Modifier.size(38.dp).clip(RoundedCornerShape(9.dp)))
            Text("DRAGIE", color = Paper, fontFamily = Headline, fontWeight = FontWeight.Bold,
                fontSize = 26.sp, letterSpacing = 1.sp)
            Spacer(Modifier.width(8.dp))
            Text("DONGHUA", color = Lime, fontFamily = Headline, fontWeight = FontWeight.Bold,
                fontSize = 26.sp, letterSpacing = 1.sp)
            Spacer(Modifier.weight(1f))
            RoundAction(Mark.Plus, "Add a show", add)
            if (catalog.refreshing) {
                Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(Modifier.size(18.dp), color = Lime, strokeWidth = 1.7.dp)
                }
            } else RoundAction(Mark.Refresh, "Refresh episodes", refresh)
        }
        CatalogStatus(catalog, refresh, modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp))
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
            val heroHeight = if (maxHeight > 570.dp) 360.dp else 308.dp
            val columns = if (maxWidth < 560.dp) 2 else 4
            val today = if (tab == HomeTab.Upcoming) deviceDate() else null
            key(tab) {
                LazyColumn(Modifier.widthIn(max = 730.dp).fillMaxWidth(),
                    contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 22.dp)) {
                    when (tab) {
                        HomeTab.History -> watchHistory(watched, expandedSeries, { series ->
                            expandedSeries = series.key.takeUnless { it == expandedSeries }
                        }, open)
                        HomeTab.Upcoming -> upcomingEpisodes(checkNotNull(today), shows, catalog.episodes, catalog.releaseDates, open)
                        HomeTab.Collection -> {
                            if (featured == null) item {
                                Column(Modifier.fillMaxWidth().padding(vertical = 60.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally) {
                                    Display("No shows yet", 33)
                                    Spacer(Modifier.height(8.dp))
                                    Text("Search the site and add the donghua you follow.", color = Dim)
                                    Spacer(Modifier.height(16.dp))
                                    Action("Add a show", add, icon = Mark.Plus)
                                }
                            } else item {
                                Crossfade(featured.key, label = "Featured series") { key ->
                                    val show = shows.firstOrNull { it.key == key } ?: featured
                                    val latest = catalog.episodes[show]?.latestReleased()
                                    Featured(show, latest, heroHeight, onDetails = { open(show, null) },
                                        onWatch = { open(show, latest) })
                                }
                                Row(Modifier.fillMaxWidth().height(36.dp), horizontalArrangement = Arrangement.Center,
                                    verticalAlignment = Alignment.CenterVertically) {
                                    shows.forEachIndexed { index, show ->
                                        val selected = featured == show
                                        Box(Modifier.size(width = 44.dp, height = 36.dp)
                                            .clip(CircleShape)
                                            .clickable(onClickLabel = "Feature ${show.title}", role = Role.Tab) { featuredIndex = index },
                                            contentAlignment = Alignment.Center) {
                                            Box(Modifier.width(if (selected) 23.dp else 6.dp).height(5.dp)
                                                .background(if (selected) Lime else Edge, CircleShape))
                                        }
                                    }
                                }
                            }
                            if (resume != null) item {
                                Display("Continue watching", 30)
                                Spacer(Modifier.height(12.dp))
                                HistoryCard(resume.series, resume.episode, resume.progress) { open(resume.series, resume.episode) }
                                Spacer(Modifier.height(23.dp))
                            }
                            if (shows.isNotEmpty()) item {
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    Display("The collection", 33, Modifier.weight(1f))
                                    Text("${shows.size} titles", color = Dim, fontSize = 13.sp)
                                }
                                Text("Press and hold a show to remove it.", color = Dim, fontSize = 12.sp)
                                Spacer(Modifier.height(14.dp))
                            }
                            for ((movie, category) in listOf(false to "SERIES", true to "MOVIES")) {
                                val titles = shows.filter { it.isMovie == movie }
                                if (titles.isEmpty()) continue
                                item(key = "category-$category") {
                                    Row(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 12.dp),
                                        verticalAlignment = Alignment.CenterVertically) {
                                        Label(category, Lime)
                                        Spacer(Modifier.width(10.dp))
                                        Text("${titles.size}", color = Dim, fontSize = 12.sp)
                                        Spacer(Modifier.width(12.dp))
                                        HorizontalDivider(Modifier.weight(1f), color = Edge)
                                    }
                                }
                                items(titles.chunked(columns), key = { row -> "$category-${row.first().key}" }) { row ->
                                    Row(Modifier.padding(bottom = 18.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                        row.forEach { show ->
                                            PosterCard(show, catalog.episodes[show]?.latestReleased(), Modifier.weight(1f),
                                                hold = { removing = show }) { open(show, null) }
                                        }
                                        repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        removing?.let { show ->
            AlertDialog(
                onDismissRequest = { removing = null },
                title = { Text("Remove ${show.title}?") },
                text = { Text("It disappears from your collection and upcoming list. Your watch progress is kept if you add it again.") },
                confirmButton = { TextButton({ remove(show); removing = null }) { Text("Remove", color = Lime, fontWeight = FontWeight.Bold) } },
                dismissButton = { TextButton({ removing = null }) { Text("Cancel", color = Paper) } },
                containerColor = Panel, titleContentColor = Paper, textContentColor = Dim
            )
        }
        Box(Modifier.fillMaxWidth().background(Panel).navigationBarsPadding(), contentAlignment = Alignment.Center) {
            Row(Modifier.widthIn(max = 570.dp).fillMaxWidth().height(58.dp).padding(horizontal = 6.dp),
                verticalAlignment = Alignment.CenterVertically) {
                HomeTab.entries.forEach { page ->
                    Tab(page, page == tab, Modifier.weight(1f)) { setTab(page) }
                }
            }
        }
    }
}

@Composable
internal fun CatalogStatus(
    catalog: Catalog, refresh: () -> Unit, series: Series? = null, modifier: Modifier = Modifier
) {
    val scope = series?.let(::setOf) ?: catalog.shows.toSet()
    val failed = catalog.failedSeries.intersect(scope)
    val checked = scope.minOfOrNull { catalog.lastChecked[it] ?: 0 } ?: 0L
    val label = when {
        catalog.refreshing -> "Checking for updates…"
        failed.isNotEmpty() -> "Couldn’t update " + failed.joinToString { it.title }
        checked == 0L -> "Episode list hasn’t been checked yet"
        else -> "Checked " + DateTimeFormatter.ofPattern("MMM d, h:mm a", Locale.US)
            .format(Instant.ofEpochMilli(checked).atZone(ZoneId.systemDefault()))
    }
    val links = LocalUriHandler.current
    Column(modifier) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), color = Dim, fontSize = 12.sp, lineHeight = 17.sp)
        if (failed.isNotEmpty() && !catalog.refreshing) TextButton(refresh) {
            Text("Retry", color = Lime, fontSize = 12.sp)
        }
    }
        Text(if (series?.isMovie == true) "Listed dates · Lucifer Donghua" else "Episode dates · TVmaze", Modifier.padding(top = 3.dp, bottom = 5.dp)
            .clickable { runCatching { links.openUri(if (series?.isMovie == true) CatalogSource.ROOT else "https://www.tvmaze.com") } },
            color = Dim, fontSize = 10.sp)
    }
}

@Composable
private fun Featured(series: Series, episode: Episode?, height: androidx.compose.ui.unit.Dp,
    onDetails: () -> Unit, onWatch: () -> Unit) {
    val shape = RoundedCornerShape(19.dp)
    BoxWithConstraints(Modifier.fillMaxWidth().height(height).clip(shape).background(Panel).border(1.dp, Edge, shape)) {
        SeriesArt(series, wide = true, modifier = Modifier.matchParentSize())
        Box(Modifier.matchParentSize().background(Brush.verticalGradient(
            0f to Color(0x1510120F), .28f to Color.Transparent, .54f to Color(0x5410120F),
            .82f to Color(0xE410120F), 1f to Ink
        )))
        Box(Modifier.matchParentSize().background(Brush.horizontalGradient(
            listOf(Ink.copy(alpha = .27f), Color.Transparent)
        )))
        val longest = series.bannerTitle.lines().maxOf { it.length }
        val titleSize = (if (maxWidth < 335.dp) 47 else 52).let { if (longest > 13) it * 13 / longest else it }.coerceAtLeast(30)
        Column(Modifier.align(Alignment.BottomStart).padding(start = 19.dp, end = 12.dp, bottom = 18.dp)) {
            Label(series.genre.uppercase(Locale.ROOT), Lime)
            Spacer(Modifier.height(6.dp))
            Display(series.bannerTitle, titleSize)
            Spacer(Modifier.height(9.dp))
            Text(listOfNotNull(series.season?.let { "Season $it" }, episode?.label, "English sub").joinToString("  ·  "),
                color = Paper.copy(alpha = .82f), fontSize = 13.sp)
            Spacer(Modifier.height(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Action(if (series.isMovie) { if (episode == null) "Details" else "Watch movie" } else if (episode == null) "Episodes" else "Watch latest", onWatch)
                if (episode != null) TextButton(onDetails) { Text(if (series.isMovie) "Details" else "Episodes", color = Paper, fontWeight = FontWeight.Bold) }
            }
        }
    }
}

@Composable
private fun PosterCard(series: Series, latest: Episode?, modifier: Modifier = Modifier, hold: () -> Unit, open: () -> Unit) {
    val haptics = LocalHapticFeedback.current
    Column(modifier.clip(RoundedCornerShape(11.dp)).combinedClickable(
        role = Role.Button, onLongClickLabel = "Remove ${series.title}",
        onLongClick = { haptics.performHapticFeedback(HapticFeedbackType.LongPress); hold() }, onClick = open
    )) {
        SeriesArt(series, wide = false,
            modifier = Modifier.fillMaxWidth().aspectRatio(.72f).clip(RoundedCornerShape(10.dp)).background(Panel))
        Spacer(Modifier.height(7.dp))
        Text(series.title, color = Paper, fontWeight = FontWeight.Bold, fontSize = 14.sp,
            lineHeight = 17.sp, minLines = 2, maxLines = 3, overflow = TextOverflow.Ellipsis)
        Text(listOfNotNull(if (series.isMovie) "Movie" else series.season?.let { "Season $it" }, latest?.label).joinToString(" · "),
            color = Dim, fontSize = 12.sp, maxLines = 1)
    }
}

@Composable
private fun Tab(page: HomeTab, active: Boolean, modifier: Modifier, tap: () -> Unit) {
    Row(
        modifier.padding(horizontal = 2.dp).clip(CircleShape)
            .background(if (active) Lime.copy(alpha = .11f) else Color.Transparent)
            .selectable(selected = active, role = Role.Tab, onClick = tap).height(46.dp),
        horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Glyph(page.mark, if (active) Lime else Dim, 17.dp)
        Text(page.name, color = if (active) Lime else Dim, fontSize = 13.sp,
            fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

private fun LazyListScope.watchHistory(
    watched: List<WatchedEpisode>,
    expandedSeries: String?,
    toggle: (Series) -> Unit,
    open: (Series, Episode?) -> Unit
) {
    item {
        Spacer(Modifier.height(18.dp))
        Display("Watch history", 40)
        Spacer(Modifier.height(18.dp))
        if (watched.isEmpty()) Text("Episodes you watch will show up here.", color = Dim)
    }
    for ((series, entries) in watched.groupBy { it.series }) {
        val expanded = expandedSeries == series.key
        item(key = series.key) {
            val shape = RoundedCornerShape(13.dp)
            val count = entries.size
            Row(Modifier.fillMaxWidth().padding(bottom = 9.dp).clip(shape).background(Panel)
                .clickable(onClickLabel = if (expanded) "Hide episodes" else "Show episodes",
                    role = Role.Button) { toggle(series) }
                .border(1.dp, if (expanded) Lime.copy(alpha = .45f) else Edge, shape).padding(9.dp),
                verticalAlignment = Alignment.CenterVertically) {
                SeriesArt(series, wide = true, modifier = Modifier.width(87.dp).height(61.dp).clip(RoundedCornerShape(8.dp)))
                Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                    Text(series.title, color = Paper, fontWeight = FontWeight.Bold)
                    Text("${entries.first().episode.label} · $count ${if (count == 1) "entry" else "entries"}",
                        color = Dim, fontSize = 12.sp)
                }
                Glyph(if (expanded) Mark.Collapse else Mark.Expand, if (expanded) Lime else Dim, 20.dp,
                    Modifier.padding(end = 6.dp))
            }
        }
        if (expanded) items(entries, key = { it.episode.url }) { (_, episode, progress) ->
            EpisodeRow(episode, progress, metadata = progress.status) { open(series, episode) }
        }
    }
}

private val WatchProgress.status: String
    get() = if (finished) "Watched" else "${(duration - position + 59_999) / 60_000} min left"

@Composable
private fun HistoryCard(series: Series, episode: Episode, progress: WatchProgress, play: () -> Unit) {
    val shape = RoundedCornerShape(13.dp)
    Row(Modifier.fillMaxWidth().clip(shape).background(Panel).clickable(role = Role.Button, onClick = play)
        .border(1.dp, Edge, shape).padding(9.dp), verticalAlignment = Alignment.CenterVertically) {
        SeriesArt(series, wide = true, modifier = Modifier.width(87.dp).height(61.dp).clip(RoundedCornerShape(8.dp)))
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(series.title, color = Paper, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("${episode.label} · ${progress.status}",
                color = Dim, fontSize = 12.sp)
            Spacer(Modifier.height(5.dp))
            LinearProgressIndicator({ progress.fraction }, Modifier.fillMaxWidth().height(3.dp).clip(CircleShape),
                color = Lime, trackColor = Edge, drawStopIndicator = {})
        }
        Glyph(if (progress.finished) Mark.Check else Mark.Play, Lime, modifier = Modifier.padding(end = 7.dp))
    }
}

@Composable
internal fun SeriesScreen(
    series: Series, episodes: List<Episode>, catalog: Catalog, refresh: () -> Unit,
    back: () -> Unit, open: (Episode) -> Unit
) {
    val progress = catalog.progress
    var oldest by rememberSaveable(series.key) { mutableStateOf(false) }
    var search by rememberSaveable(series.key) { mutableStateOf("") }
    val visible = remember(episodes, search, oldest) {
        val input = search.trim()
        val matching = if (input.isBlank()) episodes else episodes.filter { episode ->
            if (input.all(Char::isDigit)) {
                if (series.isMovie) Regex("""\d+""").find(episode.number)?.value?.startsWith(input) == true
                else episode.number.startsWith(input)
            }
            else episode.label.contains(input, true) || episode.title.contains(input, true)
        }
        if (oldest) matching.asReversed() else matching
    }
    val resume = episodes.filter { progress[it.url]?.finished == false && it.isReleased() }.maxByOrNull { progress[it.url]?.updated ?: 0 }
    val first = episodes.asReversed().firstOrNull { it.number.toDoubleOrNull() != null } ?: episodes.lastOrNull()
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(Modifier.widthIn(max = 780.dp).fillMaxSize().windowInsetsPadding(
            WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom)
        )) {
            item {
                Box(Modifier.fillMaxWidth().height(296.dp)) {
                    SeriesArt(series, wide = true, modifier = Modifier.matchParentSize())
                    Box(Modifier.matchParentSize().background(Brush.verticalGradient(
                        0f to Color(0x9010120F), .28f to Color.Transparent, 1f to Ink
                    )))
                    RoundAction(Mark.Back, "Back to collection", back,
                        Modifier.align(Alignment.TopStart).statusBarsPadding().padding(start = 15.dp, top = 6.dp))
                    Row(Modifier.align(Alignment.BottomStart).padding(horizontal = 20.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(15.dp)) {
                        SeriesArt(series, wide = false,
                            modifier = Modifier.width(83.dp).aspectRatio(.72f).clip(RoundedCornerShape(9.dp)))
                        Column(Modifier.weight(1f)) {
                            if (series.originalTitle.isNotBlank()) Label(series.originalTitle.uppercase(Locale.ROOT), Lime)
                            Spacer(Modifier.height(5.dp))
                            Display(series.title, if (series.title.length > 24) 34 else 43)
                            Spacer(Modifier.height(6.dp))
                            Text(listOfNotNull(if (series.isMovie) "Movie" else series.season?.let { "Season $it" }, series.year?.toString(), series.genre, "English sub")
                                .joinToString("  ·  "), color = Dim, fontSize = 13.sp)
                        }
                    }
                }
                Column(Modifier.padding(horizontal = 20.dp)) {
                    CatalogStatus(catalog, refresh, series, Modifier.padding(vertical = 5.dp))
                    Text(series.synopsis, Modifier.padding(top = 7.dp, bottom = 13.dp),
                        color = Dim, fontSize = 14.sp, lineHeight = 22.sp)
                    val target = resume ?: first
                    if (target != null) {
                        Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                            val actionLabel = when {
                                resume != null && series.isMovie -> "Resume movie"
                                resume != null -> "Resume ep. ${resume.number}"
                                series.season != null -> "First available"
                                else -> "Start watching"
                            }
                            Action(actionLabel, { open(target) })
                            val latest = episodes.latestReleased()
                            if (latest != null && latest != target) {
                                TextButton(onClick = { open(latest) }) { Text("Latest", color = Paper, fontWeight = FontWeight.Bold) }
                            }
                        }
                    }
                    Spacer(Modifier.height(20.dp))
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Display(if (series.isMovie) "Watch movie" else "Episodes", 35, Modifier.weight(1f))
                        if (episodes.size > 1) TextButton(onClick = { oldest = !oldest }) {
                            Glyph(Mark.Sort, Dim, 18.dp)
                            Spacer(Modifier.width(6.dp))
                            Text(if (oldest) "Oldest first" else "Newest first", color = Dim)
                        }
                    }
                    if (!series.isMovie || episodes.size > 1) OutlinedTextField(search, { search = it }, Modifier.fillMaxWidth().padding(vertical = 8.dp),
                        leadingIcon = { Glyph(Mark.Search, Dim, 19.dp) },
                        trailingIcon = if (search.isNotEmpty()) { { RoundAction(Mark.Close, "Clear search", { search = "" }) } } else null,
                        placeholder = { Text(if (series.isMovie) "Find a part" else "Find an episode", color = Dim) }, singleLine = true,
                        shape = RoundedCornerShape(12.dp))
                    if (visible.isEmpty()) Text(if (series.isMovie) "No released movie available yet." else "No episodes found.", color = Dim, modifier = Modifier.padding(vertical = 14.dp))
                }
            }
            items(visible, key = { it.url }) { episode ->
                EpisodeRow(episode, progress[episode.url]) { open(episode) }
            }
            item { Spacer(Modifier.height(14.dp)) }
        }
    }
}

@Composable
private fun EpisodeRow(episode: Episode, progress: WatchProgress?, metadata: String = episode.released, tap: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = tap)
        .padding(horizontal = 20.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
        val small = episode.number.length <= 4
        Box(Modifier.size(45.dp).background(Panel, RoundedCornerShape(9.dp)), contentAlignment = Alignment.Center) {
            if (small) Text(episode.number.padStart(2, '0'), fontFamily = Headline, fontWeight = FontWeight.Bold,
                fontSize = 22.sp, color = if (progress != null) Lime else Dim)
            else Glyph(Mark.Play, Dim, 17.dp)
        }
        Column(Modifier.weight(1f).padding(horizontal = 13.dp)) {
            Text(episode.label + when {
                episode.isPreview -> " · Preview"
                !episode.isReleased() -> " · Upcoming"
                else -> ""
            }, color = Paper, fontWeight = FontWeight.Bold)
            if (metadata.isNotBlank()) Text(metadata, color = Dim, fontSize = 12.sp)
        }
        Glyph(if (progress?.finished == true) Mark.Check else Mark.Play, if (progress != null) Lime else Dim,
            modifier = Modifier.padding(end = 5.dp), size = 19.dp)
    }
    HorizontalDivider(Modifier.padding(horizontal = 20.dp), color = Edge.copy(alpha = .58f))
}


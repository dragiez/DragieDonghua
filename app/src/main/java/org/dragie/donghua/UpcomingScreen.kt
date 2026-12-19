package org.dragie.donghua

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.delay
import java.time.Duration
import java.time.LocalDate
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

private val dateFormat = DateTimeFormatter.ofPattern("EEEE, MMM d, uuuu", Locale.US)
private val shortDateFormat = DateTimeFormatter.ofPattern("EEEE, MMM d", Locale.US)

@Composable
internal fun deviceDate(): LocalDate {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var clock by remember { mutableStateOf(ZonedDateTime.now()) }
    DisposableEffect(context, lifecycle) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                clock = ZonedDateTime.now()
            }
        }
        val changes = IntentFilter().apply {
            addAction(Intent.ACTION_DATE_CHANGED)
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
        }
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) clock = ZonedDateTime.now()
        }
        ContextCompat.registerReceiver(context, receiver, changes, ContextCompat.RECEIVER_NOT_EXPORTED)
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            context.unregisterReceiver(receiver)
        }
    }
    LaunchedEffect(clock) {
        val now = ZonedDateTime.now()
        val nextDay = now.toLocalDate().plusDays(1).atStartOfDay(now.zone)
        delay(Duration.between(now, nextDay).toMillis().coerceAtLeast(1))
        clock = ZonedDateTime.now()
    }
    return clock.toLocalDate()
}

private data class ScheduledEpisode(val series: Series, val number: Int, val date: LocalDate)

internal fun LazyListScope.upcomingEpisodes(
    today: LocalDate,
    shows: List<Series>,
    episodes: Map<Series, List<Episode>>,
    releaseDates: Map<Series, Map<Int, LocalDate>>,
    open: (Series, Episode?) -> Unit
) {
    val schedules = shows.filterNot { it.isMovie }.associateWith { series ->
        upcomingDates(series, releaseDates[series].orEmpty(), episodes[series].orEmpty(), today)
    }
    val schedule = schedules.flatMap { (series, dates) ->
        dates.map { (number, date) -> ScheduledEpisode(series, number, date) }
    }
    val order = { scheduled: ScheduledEpisode -> shows.indexOf(scheduled.series) }
    val dueToday = schedule.filter { it.date == today }.sortedBy(order)
    val upcoming = schedule.filter { it.date > today && it.date <= today.plusDays(7) }
        .groupBy { it.date }.toSortedMap()
    item {
        Spacer(Modifier.height(18.dp))
        Display("Upcoming episodes", 40)
        Spacer(Modifier.height(8.dp))
        Text(today.format(dateFormat), color = Dim, fontSize = 14.sp)
        Spacer(Modifier.height(26.dp))
        Display("Today", 29)
        Spacer(Modifier.height(11.dp))
        if (dueToday.isEmpty()) Text("No episodes scheduled today.", color = Dim)
    }
    for ((series, number) in dueToday) {
        item(key = "today-${series.key}-$number") {
            val available = episodes[series].orEmpty().firstOrNull {
                it.number.toIntOrNull() == number && it.isReleased(today)
            }
            ReleaseCard(series, "Episode $number", if (available == null) Mark.Arrow else Mark.Play) {
                open(series, available)
            }
        }
    }
    item {
        Spacer(Modifier.height(22.dp))
        Display("Next 7 days", 29)
        Spacer(Modifier.height(3.dp))
        if (upcoming.isEmpty()) Text("No release dates announced.", color = Dim,
            modifier = Modifier.padding(top = 12.dp))
    }
    for ((date, entries) in upcoming) {
        item(key = date.toString()) {
            val whenExpected = if (date == today.plusDays(1)) "Tomorrow · ${date.format(shortDateFormat)}"
                else date.format(shortDateFormat)
            Text(whenExpected, Modifier.padding(top = 14.dp, bottom = 8.dp), color = Paper,
                fontWeight = FontWeight.Bold, fontSize = 14.sp)
        }
        for ((series, number) in entries.sortedBy(order)) {
            item(key = "${series.key}-$number") {
                ReleaseCard(series, "Episode $number", Mark.Arrow) { open(series, null) }
            }
        }
    }
    val unannounced = shows.filter { series -> !series.isMovie &&
        schedules[series].orEmpty().values.none { it > today }
    }
    if (unannounced.isNotEmpty()) {
        item {
            Spacer(Modifier.height(22.dp))
            Display("Awaiting dates", 29)
            Spacer(Modifier.height(12.dp))
        }
        for (series in unannounced) item(key = "unannounced-${series.key}") {
            ReleaseCard(series, "Next release unannounced", Mark.Arrow) { open(series, null) }
        }
    }
}

@Composable
private fun ReleaseCard(series: Series, status: String, icon: Mark, open: () -> Unit) {
    val shape = RoundedCornerShape(13.dp)
    Row(Modifier.fillMaxWidth().padding(bottom = 8.dp).clip(shape).background(Panel)
        .clickable(role = Role.Button, onClick = open).border(1.dp, Edge, shape).padding(9.dp),
        verticalAlignment = Alignment.CenterVertically) {
        SeriesArt(series, wide = true, modifier = Modifier.width(77.dp).height(54.dp).clip(RoundedCornerShape(8.dp)))
        Column(Modifier.weight(1f).padding(horizontal = 11.dp)) {
            Text(series.title, color = Paper, fontWeight = FontWeight.Bold)
            Text(status, color = if (icon == Mark.Play) Lime else Dim, fontSize = 12.sp)
        }
        Glyph(icon, if (icon == Mark.Play) Lime else Dim, size = 19.dp, modifier = Modifier.padding(end = 5.dp))
    }
}

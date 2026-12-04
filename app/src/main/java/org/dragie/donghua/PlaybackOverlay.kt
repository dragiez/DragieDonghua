package org.dragie.donghua

import android.media.AudioManager
import android.provider.Settings
import android.view.Window
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.IconButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import java.util.Locale
import kotlin.math.roundToInt

private enum class PlayerMenu { Settings, Captions, Quality, Speed, Audio }
private enum class Level { Brightness, Volume }
private data class LevelReading(val level: Level, val fraction: Float)
private data class TrackOption(val name: String, val group: Tracks.Group, val index: Int)

@Composable
internal fun PlaybackOverlay(
    player: Player,
    title: String,
    episode: String,
    fullscreen: Boolean,
    onFullscreen: () -> Unit,
    modifier: Modifier = Modifier
) {
    val activity = checkNotNull(LocalActivity.current)
    val window = activity.window
    val audio = remember(activity) { activity.getSystemService(AudioManager::class.java) }
    var shown by remember { mutableStateOf(true) }
    var interaction by remember { mutableIntStateOf(0) }
    var menu by remember { mutableStateOf<PlayerMenu?>(null) }
    var reading by remember { mutableStateOf<LevelReading?>(null) }
    var adjusting by remember { mutableStateOf(false) }
    var readingVersion by remember { mutableIntStateOf(0) }
    var scrub by remember { mutableStateOf<Float?>(null) }
    var playRequested by remember { mutableStateOf(player.playWhenReady) }
    var playbackState by remember { mutableIntStateOf(player.playbackState) }
    var seekable by remember { mutableStateOf(player.isCurrentMediaItemSeekable) }
    var tracks by remember { mutableStateOf(player.currentTracks) }
    var selection by remember { mutableStateOf(player.trackSelectionParameters) }
    var speed by remember { mutableFloatStateOf(player.playbackParameters.speed) }
    var elapsed by remember { mutableLongStateOf(player.currentPosition) }
    var duration by remember { mutableLongStateOf(player.duration.coerceAtLeast(0)) }
    var buffered by remember { mutableLongStateOf(player.bufferedPosition) }

    fun updateTime() {
        elapsed = player.currentPosition
        duration = player.duration.coerceAtLeast(0)
        buffered = player.bufferedPosition
    }

    fun reveal() {
        shown = true
        interaction++
    }

    fun currentLevel(level: Level): Float = when (level) {
        Level.Brightness -> window.level()
        Level.Volume -> audio.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() /
            audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
    }

    fun setLevel(level: Level, fraction: Float) {
        val value = when (level) {
            Level.Brightness -> fraction.coerceIn(.01f, 1f).also { window.setPlaybackBrightness(it) }
            Level.Volume -> {
                val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
                val step = (max * fraction.coerceIn(0f, 1f)).roundToInt()
                if (step != audio.getStreamVolume(AudioManager.STREAM_MUSIC)) {
                    audio.setStreamVolume(AudioManager.STREAM_MUSIC, step, 0)
                }
                currentLevel(Level.Volume)
            }
        }
        reading = LevelReading(level, value)
        readingVersion++
    }

    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) {
                val previous = playbackState
                playRequested = player.playWhenReady
                playbackState = player.playbackState
                seekable = player.isCurrentMediaItemSeekable
                tracks = player.currentTracks
                selection = player.trackSelectionParameters
                speed = player.playbackParameters.speed
                updateTime()
                if (playbackState == Player.STATE_ENDED && previous != playbackState) reveal()
            }
        }
        player.addListener(listener)
        onDispose { player.removeListener(listener) }
    }

    LaunchedEffect(shown, player) {
        if (!shown) return@LaunchedEffect
        while (isActive) {
            updateTime()
            delay(250)
        }
    }

    val ended = playbackState == Player.STATE_ENDED
    LaunchedEffect(shown, playRequested, ended, interaction, menu, scrub != null, adjusting) {
        if (shown && playRequested && !ended && menu == null && scrub == null && !adjusting) {
            delay(3_600)
            shown = false
        }
    }

    LaunchedEffect(readingVersion, adjusting) {
        if (!adjusting) {
            delay(950)
            reading = null
        }
    }

    val canSeek = seekable && duration > 0
    val captions = remember(tracks) { tracks.options(C.TRACK_TYPE_TEXT) }
    val qualities = remember(tracks) { tracks.options(C.TRACK_TYPE_VIDEO).distinctBy { it.name } }
    val audioTracks = remember(tracks) { tracks.options(C.TRACK_TYPE_AUDIO) }
    val justBuffered = playbackState == Player.STATE_BUFFERING && playRequested
    val interactionSource = remember { MutableInteractionSource() }
    val surfaceAction = if (shown) "Hide playback controls" else "Show playback controls"

    Box(modifier) {
        Box(Modifier.matchParentSize()
            .semantics {
                contentDescription = surfaceAction
                customActions = listOf(Level.Brightness, Level.Volume).flatMap { level ->
                    val name = level.name.lowercase(Locale.ROOT)
                    listOf(
                        CustomAccessibilityAction("Increase $name") {
                            setLevel(level, currentLevel(level) + .1f)
                            true
                        },
                        CustomAccessibilityAction("Decrease $name") {
                            setLevel(level, currentLevel(level) - .1f)
                            true
                        }
                    )
                }
            }
            .clickable(interactionSource, indication = null, role = Role.Button) {
                if (shown) shown = false else reveal()
            }
            .pointerInput(window, audio) {
                var level = Level.Brightness
                var fraction = 0f
                fun finish() {
                    adjusting = false
                    if (shown) interaction++
                }
                detectVerticalDragGestures(
                    onDragStart = { start ->
                        level = if (start.x < size.width / 2f) Level.Brightness else Level.Volume
                        fraction = currentLevel(level)
                        adjusting = true
                        setLevel(level, fraction)
                    },
                    onDragEnd = ::finish,
                    onDragCancel = ::finish
                ) { change, delta ->
                    change.consume()
                    val distance = (size.height * .75f).coerceAtLeast(126.dp.toPx())
                    fraction = (fraction - delta / distance).coerceIn(0f, 1f)
                    setLevel(level, fraction)
                }
            }
        )

        AnimatedVisibility(shown, Modifier.matchParentSize(), enter = fadeIn(), exit = fadeOut()) {
            Box(Modifier.fillMaxSize()) {
                Box(Modifier.matchParentSize().background(Brush.verticalGradient(
                    0f to Color.Black.copy(alpha = if (fullscreen) .77f else .22f),
                    .42f to Color.Black.copy(alpha = .18f),
                    .62f to Color.Black.copy(alpha = .32f),
                    1f to Color.Black.copy(alpha = .94f)
                )))
                if (fullscreen) {
                    Row(Modifier.align(Alignment.TopStart).fillMaxWidth().displayCutoutPadding()
                        .padding(start = 9.dp, end = 20.dp, top = 7.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        PlayerAction(Mark.Back, "Exit fullscreen", onFullscreen)
                        Column(Modifier.padding(start = 4.dp)) {
                            Text(title, color = Paper, fontWeight = FontWeight.Bold, fontSize = 15.sp,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(episode, color = Dim, fontSize = 12.sp, maxLines = 1,
                                overflow = TextOverflow.Ellipsis)
                        }
                    }
                }

                Row(Modifier.align(Alignment.Center), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(if (fullscreen) 30.dp else 18.dp)) {
                    SkipAction(Mark.Rewind, "Back 10 seconds", canSeek) {
                        player.seekBack()
                        updateTime()
                        reveal()
                    }
                    PlayerAction(
                        when {
                            ended -> Mark.Replay
                            playRequested -> Mark.Pause
                            else -> Mark.Play
                        },
                        when {
                            ended -> "Replay"
                            playRequested -> "Pause"
                            else -> "Play"
                        },
                        {
                            if (ended) {
                                player.seekToDefaultPosition()
                                player.play()
                            } else if (playRequested) player.pause() else player.play()
                            reveal()
                        },
                        size = if (fullscreen) 66.dp else 56.dp,
                        highlight = true
                    )
                    SkipAction(Mark.Forward, "Forward 10 seconds", canSeek) {
                        player.seekForward()
                        updateTime()
                        reveal()
                    }
                }

                Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().displayCutoutPadding()
                    .padding(horizontal = if (fullscreen) 24.dp else 13.dp)) {
                    val shownPosition = scrub?.let { (it * duration).toLong() } ?: elapsed
                    SeekBar(
                        fraction = if (duration > 0) (shownPosition.toFloat() / duration).coerceIn(0f, 1f) else 0f,
                        buffer = if (duration > 0) (buffered.toFloat() / duration).coerceIn(0f, 1f) else 0f,
                        enabled = canSeek,
                        onScrub = { scrub = it },
                        onSeek = {
                            scrub?.let { player.seekTo((it * duration).toLong()) }
                            scrub = null
                            updateTime()
                            reveal()
                        }
                    )
                    Row(Modifier.fillMaxWidth().offset(y = (-4).dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(timestamp(shownPosition), color = Paper, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        Text(if (duration > 0) " / ${timestamp(duration)}" else "",
                            color = Dim, fontSize = 12.sp, maxLines = 1)
                        Spacer(Modifier.weight(1f))
                        if (captions.isNotEmpty()) {
                            Box {
                                PlayerAction(Mark.Captions, "Subtitles", { menu = PlayerMenu.Captions },
                                    accented = captions.any { it.group.isTrackSelected(it.index) })
                                DropdownMenu(menu == PlayerMenu.Captions, { menu = null },
                                    modifier = Modifier.heightIn(max = 290.dp), containerColor = Panel) {
                                    TrackMenu(player, C.TRACK_TYPE_TEXT, captions, "Off", selection.disabledTrackTypes,
                                        { menu = null; reveal() })
                                }
                            }
                        }
                        Box {
                            PlayerAction(Mark.Settings, "Playback settings", { menu = PlayerMenu.Settings })
                            DropdownMenu(menu != null && menu != PlayerMenu.Captions, { menu = null },
                                modifier = Modifier.heightIn(max = 290.dp), containerColor = Panel) {
                                when (menu) {
                                    PlayerMenu.Quality -> {
                                        MenuChoice("Quality", { menu = PlayerMenu.Settings }, icon = Mark.Back)
                                        TrackMenu(player, C.TRACK_TYPE_VIDEO, qualities, "Auto", selection.disabledTrackTypes,
                                            { menu = null; reveal() })
                                    }
                                    PlayerMenu.Audio -> {
                                        MenuChoice("Audio", { menu = PlayerMenu.Settings }, icon = Mark.Back)
                                        TrackMenu(player, C.TRACK_TYPE_AUDIO, audioTracks, "Auto", selection.disabledTrackTypes,
                                            { menu = null; reveal() })
                                    }
                                    PlayerMenu.Speed -> {
                                        MenuChoice("Speed", { menu = PlayerMenu.Settings }, icon = Mark.Back)
                                        for (rate in listOf(.5f, .75f, 1f, 1.25f, 1.5f, 2f)) {
                                            MenuChoice(rateLabel(rate), {
                                                player.setPlaybackSpeed(rate)
                                                menu = null
                                                reveal()
                                            }, if (speed == rate) Mark.Check else null)
                                        }
                                    }
                                    else -> {
                                        MenuChoice("Speed   ${rateLabel(speed)}", { menu = PlayerMenu.Speed }, Mark.Arrow)
                                        if (qualities.size > 1) {
                                            MenuChoice("Quality", { menu = PlayerMenu.Quality }, Mark.Arrow)
                                        }
                                        if (audioTracks.size > 1) {
                                            MenuChoice("Audio", { menu = PlayerMenu.Audio }, Mark.Arrow)
                                        }
                                    }
                                }
                            }
                        }
                        PlayerAction(if (fullscreen) Mark.Exit else Mark.Screen,
                            if (fullscreen) "Exit fullscreen" else "Enter fullscreen", { reveal(); onFullscreen() })
                    }
                }
            }
        }

        if (justBuffered) {
            CircularProgressIndicator(
                Modifier.align(if (shown) Alignment.TopCenter else Alignment.Center)
                    .padding(top = if (shown) 9.dp else 0.dp).size(23.dp),
                color = Lime, strokeWidth = 2.dp
            )
        }

        reading?.let {
            LevelBadge(it, Modifier.align(
                if (it.level == Level.Brightness) Alignment.CenterStart else Alignment.CenterEnd
            ).displayCutoutPadding().padding(horizontal = 13.dp))
        }
    }
}

@Composable
private fun PlayerAction(
    icon: Mark, name: String, action: () -> Unit, size: Dp = 48.dp,
    highlight: Boolean = false, accented: Boolean = false
) {
    IconButton(action, Modifier.size(size).semantics { contentDescription = name }) {
        if (highlight) {
            Box(Modifier.fillMaxSize().background(Lime, CircleShape), contentAlignment = Alignment.Center) {
                Glyph(icon, Ink, 29.dp)
            }
        } else {
            Glyph(icon, if (accented) Lime else Paper, 22.dp)
        }
    }
}

@Composable
private fun SkipAction(icon: Mark, name: String, enabled: Boolean, action: () -> Unit) {
    IconButton(action, Modifier.size(48.dp).semantics { contentDescription = name }, enabled = enabled) {
        val color = if (enabled) Paper else Dim.copy(alpha = .45f)
        Box(contentAlignment = Alignment.Center) {
            Glyph(icon, color, 32.dp)
            Text("10", color = color, fontSize = 10.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.offset(y = 1.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SeekBar(
    fraction: Float, buffer: Float, enabled: Boolean,
    onScrub: (Float) -> Unit, onSeek: () -> Unit
) {
    Slider(fraction, onScrub, Modifier.fillMaxWidth().height(32.dp).semantics {
        contentDescription = "Playback position"
    }, enabled = enabled, onValueChangeFinished = onSeek,
        thumb = { Box(Modifier.size(11.dp).background(if (enabled) Lime else Dim, CircleShape)) },
        track = { state ->
            Canvas(Modifier.fillMaxWidth().height(3.dp)) {
                val radius = CornerRadius(size.height / 2)
                drawRoundRect(Paper.copy(alpha = .24f), cornerRadius = radius)
                if (buffer > 0f) drawRoundRect(Paper.copy(alpha = .43f),
                    size = Size(size.width * buffer, size.height), cornerRadius = radius)
                if (state.value > 0f) drawRoundRect(Lime,
                    size = Size(size.width * state.value, size.height), cornerRadius = radius)
            }
        }
    )
}

@Composable
private fun LevelBadge(reading: LevelReading, modifier: Modifier) {
    val shape = RoundedCornerShape(18.dp)
    val percentage = (reading.fraction * 100).roundToInt()
    val icon = when {
        reading.level == Level.Brightness -> Mark.Brightness
        percentage == 0 -> Mark.Muted
        else -> Mark.Volume
    }
    Column(modifier.width(53.dp).background(Ink.copy(alpha = .9f), shape).border(1.dp, Edge, shape)
        .semantics { contentDescription = "${reading.level.name} $percentage percent" }
        .padding(vertical = 10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Glyph(icon, Lime, 19.dp)
        Spacer(Modifier.height(8.dp))
        Canvas(Modifier.width(4.dp).height(52.dp)) {
            val radius = CornerRadius(size.width / 2)
            drawRoundRect(Edge, cornerRadius = radius)
            val height = size.height * reading.fraction
            if (height > 0) drawRoundRect(Lime, topLeft = Offset(0f, size.height - height),
                size = Size(size.width, height), cornerRadius = radius)
        }
        Spacer(Modifier.height(5.dp))
        Text("$percentage%", color = Paper, fontSize = 11.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun MenuChoice(text: String, action: () -> Unit, icon: Mark? = null) {
    DropdownMenuItem(text = { Text(text, color = Paper) }, onClick = action,
        trailingIcon = icon?.let { mark -> { Glyph(mark, Lime, size = 17.dp) } })
}

@Composable
private fun TrackMenu(
    player: Player, type: Int, tracks: List<TrackOption>, defaultLabel: String,
    disabled: Set<Int>, close: () -> Unit
) {
    val text = type == C.TRACK_TYPE_TEXT
    val selection = player.trackSelectionParameters
    MenuChoice(defaultLabel, {
        player.trackSelectionParameters = selection.buildUpon().clearOverridesOfType(type)
            .setTrackTypeDisabled(type, text).build()
        close()
    }, if ((text && type in disabled) || (!text && selection.overrides.values.none { it.type == type })) Mark.Check else null)
    for (track in tracks) {
        val active = if (text) track.group.isTrackSelected(track.index) else
            selection.overrides[track.group.mediaTrackGroup]?.trackIndices?.contains(track.index) == true
        MenuChoice(track.name, {
            player.trackSelectionParameters = selection.buildUpon().setTrackTypeDisabled(type, false)
                .setOverrideForType(TrackSelectionOverride(track.group.mediaTrackGroup, track.index)).build()
            close()
        }, if (active) Mark.Check else null)
    }
}

private fun Tracks.options(type: Int): List<TrackOption> = groups.filter { it.type == type }.flatMap { group ->
    (0 until group.length).filter(group::isTrackSupported).map { index ->
        val format = group.getTrackFormat(index)
        val label = format.label?.takeIf(String::isNotBlank)
            ?: format.language?.takeUnless { it == "und" }?.let {
                Locale.forLanguageTag(it).getDisplayLanguage(Locale.getDefault()).ifBlank { it }
            }
        val name = when {
            type == C.TRACK_TYPE_VIDEO && format.height > 0 -> "${format.height}p"
            label != null -> label
            type == C.TRACK_TYPE_AUDIO -> "Audio ${index + 1}"
            else -> "Track ${index + 1}"
        }
        TrackOption(name, group, index)
    }
}

private fun rateLabel(rate: Float): String = "${rate.toString().removeSuffix(".0")}×"

private fun timestamp(ms: Long): String {
    val seconds = ms.coerceAtLeast(0) / 1000
    return if (seconds >= 3600) {
        String.format(Locale.ROOT, "%d:%02d:%02d", seconds / 3600, seconds / 60 % 60, seconds % 60)
    } else String.format(Locale.ROOT, "%d:%02d", seconds / 60, seconds % 60)
}

private fun Window.level(): Float {
    val value = attributes.screenBrightness
    return if (value >= 0f) value
    else (Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS, 128) / 255f)
        .coerceIn(0f, 1f)
}

internal fun Window.setPlaybackBrightness(value: Float) {
    attributes = attributes.apply { screenBrightness = value }
}

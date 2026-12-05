package org.dragie.donghua

import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.ActivityInfo
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.util.Log
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
internal fun WatchScreen(
    series: Series, episode: Episode, episodes: List<Episode>, model: CatalogModel,
    back: () -> Unit, play: (Episode) -> Unit
) = key(episode.url) {
    val activity = checkNotNull(LocalActivity.current)
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val catalog by model.catalog.collectAsStateWithLifecycle()
    val initialProgress = remember { catalog.progress[episode.url] }
    var position by remember { mutableLongStateOf(initialProgress?.takeUnless { it.finished }?.position ?: 0L) }
    var servers by remember { mutableStateOf<List<Server>>(emptyList()) }
    var selected by remember { mutableStateOf<Server?>(null) }
    var failed by remember { mutableStateOf(emptySet<Server>()) }
    var pending by remember { mutableStateOf(true) }
    var listError by remember { mutableStateOf(false) }
    var premiumRequired by remember { mutableStateOf(false) }
    var active by remember { mutableStateOf(false) }
    var preview by remember { mutableStateOf(!episode.isReleased()) }
    var autoFallback by remember { mutableStateOf(true) }
    var fullscreen by rememberSaveable { mutableStateOf(false) }
    var sheet by remember { mutableStateOf(false) }
    var listAttempt by remember { mutableIntStateOf(0) }
    var streamAttempt by remember { mutableIntStateOf(0) }
    var externalError by remember { mutableStateOf(false) }
    var currentVideo by remember { mutableStateOf<VideoSource?>(null) }
    var backups by remember { mutableStateOf(emptyList<String>()) }
    var streamStart by remember { mutableIntStateOf(0) }

    val player = remember {
        val renderers = DefaultRenderersFactory(activity).setEnableDecoderFallback(true)
        if (Build.HARDWARE == "ranchu" || Build.HARDWARE == "goldfish") {
            // The emulator's host decoder can render corrupted frames for some cropped H.264 streams.
            renderers.setMediaCodecSelector { mime, secure, tunneling ->
                MediaCodecSelector.DEFAULT.getDecoderInfos(mime, secure, tunneling)
                    .sortedBy { it.name.contains("goldfish") }
            }
        }
        ExoPlayer.Builder(activity, renderers)
            .setSeekBackIncrementMs(10_000)
            .setSeekForwardIncrementMs(10_000)
            .build().apply {
                setAudioAttributes(AudioAttributes.DEFAULT, true)
                setHandleAudioBecomingNoisy(true)
                trackSelectionParameters = trackSelectionParameters.buildUpon()
                    .setPreferredTextLanguages("en", "en-auto").build()
            }
    }

    fun storePosition() {
        if (!active || preview || player.duration <= 0) return
        position = player.currentPosition
        model.save(episode, position, player.duration)
    }

    fun select(server: Server, automatic: Boolean = false) {
        storePosition()
        autoFallback = automatic
        pending = true
        active = false
        preview = !episode.isReleased()
        player.stop()
        selected = server
        failed = failed - server
        externalError = false
        streamAttempt++
    }

    fun startStream(server: Server, video: VideoSource, url: String) {
        PlaybackLog.write("stream ${video.mime} ${url.take(120)}")
        currentVideo = video
        streamStart++
        val item = MediaItem.Builder().setUri(url).setMimeType(video.mime)
            .setSubtitleConfigurations(video.captions.map { caption ->
                MediaItem.SubtitleConfiguration.Builder(Uri.parse(caption.url))
                    .setMimeType(if (Uri.parse(caption.url).path.orEmpty().endsWith(".srt", true))
                        MimeTypes.APPLICATION_SUBRIP else MimeTypes.TEXT_VTT)
                    .setLanguage(caption.language).setLabel(caption.label).build()
            }).build()
        val http = DefaultHttpDataSource.Factory()
            .setUserAgent(server.userAgent)
            .setConnectTimeoutMs(8_000).setReadTimeoutMs(8_000)
            .setDefaultRequestProperties(server.mediaHeaders())
        val factory = DefaultMediaSourceFactory(http)
        val main = factory.createMediaSource(item)
        val source = video.audioUrl?.let { audio ->
            MergingMediaSource(main, factory.createMediaSource(MediaItem.fromUri(audio)))
        } ?: main
        player.setMediaSource(source, if (preview) 0 else position)
        player.prepare()
        player.playWhenReady = lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
    }

    fun fail(server: Server, reason: String) {
        PlaybackLog.write("FAIL ${server.host} [${server.label}] ${episode.url}: $reason")
        storePosition()
        active = false
        failed = failed + server
        pending = false
        player.stop()
        // Keep trying the other servers (resuming at the saved position) unless the user picked this one.
        if (autoFallback) orderedServers(servers, null).firstOrNull { it !in failed }
            ?.let { select(it, automatic = true) }
    }

    DisposableEffect(player, lifecycle) {
        val listener = object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_READY && !active) {
                    PlaybackLog.write("ready ${selected?.host}")
                    pending = false
                    active = true
                    selected?.let(model.library::remember)
                }
                if (playbackState == Player.STATE_ENDED) storePosition()
            }

            override fun onPlayerError(error: PlaybackException) {
                var cause: Throwable? = error
                while (cause != null && cause !is androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException) cause = cause.cause
                (cause as? androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException)?.let {
                    PlaybackLog.write("HTTP ${it.responseCode} for ${it.dataSpec.uri}\n      headers=${it.dataSpec.httpRequestHeaders.keys} resp=${it.headerFields.filterKeys { k -> k != null }.mapValues { v -> v.value.joinToString().take(80) }}")
                }
                PlaybackLog.write("player error ${selected?.host}: ${error.errorCodeName} auto=$autoFallback " +
                    "at ${player.currentPosition / 1000}s, video=${player.videoFormat?.let { "${it.width}x${it.height}@${it.frameRate} ${it.codecs}" }}", error)
                val server = selected ?: return
                val video = currentVideo
                // Before giving up on this server, try its other links to the same stream.
                if (!active && video != null && backups.isNotEmpty()) {
                    val next = backups.first()
                    backups = backups.drop(1)
                    PlaybackLog.write("retrying ${server.host} with backup link")
                    player.stop()
                    startStream(server, video, next)
                    return
                }
                fail(server, error.errorCodeName)
            }
        }
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) {
                storePosition()
                player.pause()
            }
        }
        player.addListener(listener)
        lifecycle.addObserver(observer)
        onDispose {
            storePosition()
            lifecycle.removeObserver(observer)
            player.removeListener(listener)
            player.release()
        }
    }

    LaunchedEffect(player) {
        while (isActive) {
            delay(3_000)
            if (player.isPlaying) storePosition()
        }
    }

    LaunchedEffect(listAttempt) {
        pending = true
        listError = false
        premiumRequired = false
        try {
            servers = model.source.servers(episode)
            val preferred = model.library.preferredServer()
            select(orderedServers(servers, preferred).first(), automatic = true)
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            Log.w("DragiePlayback", "Episode has no available server list", error)
            listError = true
            premiumRequired = error is PremiumAccessRequired
            pending = false
        }
    }

    LaunchedEffect(streamAttempt) {
        val server = selected ?: return@LaunchedEffect
        try {
            PlaybackLog.write("try ${server.host} [${server.label}] ${server.url}")
            val video = model.source.resolve(server, episode)
            if (video == null) {
                fail(server, "no playable stream found on host page")
                return@LaunchedEffect
            }
            preview = video.preview || !episode.isReleased()
            if (preview) {
                fail(server, "host only has a preview")
                return@LaunchedEffect
            }
            backups = video.alternates
            startStream(server, video, video.url)
            // Wait for the stream to start; a backup link restarts the clock.
            var startedAt = streamStart
            do {
                startedAt = streamStart
                delay(32_000)
            } while (streamStart != startedAt)
            if (pending) fail(server, "timed out after 32s without starting")
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            PlaybackLog.write("${server.host} could not resolve this episode", error)
            fail(server, "resolve error ${error.javaClass.simpleName}: ${error.message?.take(120)}")
        }
    }

    DisposableEffect(fullscreen, activity) {
        val window = activity.window
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val bars = WindowCompat.getInsetsController(window, window.decorView)
        activity.requestedOrientation = if (fullscreen) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            else ActivityInfo.SCREEN_ORIENTATION_USER_PORTRAIT
        if (fullscreen) {
            bars.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            bars.hide(WindowInsetsCompat.Type.systemBars())
        } else {
            bars.show(WindowInsetsCompat.Type.systemBars())
        }
        onDispose {
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            if (fullscreen) {
                activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_USER_PORTRAIT
                bars.show(WindowInsetsCompat.Type.systemBars())
            }
        }
    }

    DisposableEffect(activity) {
        val brightness = activity.window.attributes.screenBrightness
        val previousStream = activity.volumeControlStream
        activity.volumeControlStream = AudioManager.STREAM_MUSIC
        onDispose {
            activity.window.setPlaybackBrightness(brightness)
            activity.volumeControlStream = previousStream
        }
    }

    BackHandler { if (fullscreen) fullscreen = false else back() }

    fun openHost() {
        val url = selected?.url ?: return
        try {
            activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE))
        } catch (_: ActivityNotFoundException) {
            externalError = true
        }
    }

    val index = episodes.indexOfFirst { it.url == episode.url }
    val upcoming = episodes.getOrNull(index - 1)
    val previous = episodes.getOrNull(index + 1)
    val error = listError || (!pending && !active)
    val current = selected

    val viewport = if (fullscreen) Modifier.background(Color.Black) else Modifier.windowInsetsPadding(WindowInsets.safeDrawing)
    Box(Modifier.fillMaxSize().then(viewport), contentAlignment = Alignment.TopCenter) {
        val content = if (fullscreen) Modifier.fillMaxSize() else Modifier.widthIn(max = 780.dp).fillMaxSize()
        Column(content) {
            if (!fullscreen) {
                Row(Modifier.fillMaxWidth().height(62.dp).padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    RoundAction(Mark.Back, "Back to episodes", back)
                    Column(Modifier.weight(1f).padding(horizontal = 9.dp)) {
                        Label("NOW PLAYING", Lime)
                        Text(series.title, color = Paper, fontWeight = FontWeight.Bold)
                    }
                    if (servers.isNotEmpty()) RoundAction(Mark.Servers, "Choose a server", { sheet = true })
                }
            }
            val frame = if (fullscreen) Modifier.fillMaxSize() else Modifier.fillMaxWidth().aspectRatio(16 / 9f)
            VideoPane(player, series, episode, pending, error, listError, premiumRequired, current, externalError, frame, fullscreen,
                toggleFullscreen = { fullscreen = !fullscreen },
                retry = { if (listError) listAttempt++ else current?.let { select(it) } }, openHost = ::openHost)

            if (!fullscreen) {
                LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(bottom = 25.dp)) {
                    item {
                        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 18.dp)) {
                            Display(episode.label, 43)
                            Spacer(Modifier.height(6.dp))
                            if (episode.date.isNotBlank()) Text(episode.released, color = Dim, fontSize = 13.sp)
                            if (preview) Text("The source currently lists a preview.", color = Lime, fontSize = 13.sp)
                            Spacer(Modifier.height(15.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                                if (previous != null) Action("Previous", { play(previous) }, icon = Mark.Back, bright = false)
                                if (upcoming != null) Action(if (series.isMovie) "Next part" else "Next episode", { play(upcoming) }, icon = Mark.Next)
                            }
                            Spacer(Modifier.height(16.dp))
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Display("Servers", 32, Modifier.weight(1f))
                                if (servers.isNotEmpty()) Text("${servers.size} available", color = Dim, fontSize = 13.sp)
                            }
                        }
                    }
                    items(servers, key = { it.url + it.label }) { server ->
                        ServerRow(server, server == current, server in failed, Modifier.padding(horizontal = 20.dp)) {
                            select(server)
                        }
                        Spacer(Modifier.height(8.dp))
                    }
                }
            }
        }
        if (fullscreen && (pending || error)) {
            RoundAction(Mark.Back, "Exit fullscreen", { fullscreen = false },
                Modifier.align(Alignment.TopStart).displayCutoutPadding().padding(11.dp))
        }
    }
    if (sheet) ServerPicker(servers, current, failed, { sheet = false }) { server ->
        sheet = false
        select(server)
    }
}

private fun orderedServers(servers: List<Server>, preferred: String?): List<Server> = servers.sortedBy {
    when {
        it.label + " · " + it.host == preferred -> 0
        it.host == "Rumble" -> 1
        else -> 2
    }
}

private fun Server.mediaHeaders(): Map<String, String> {
    val uri = Uri.parse(url)
    val origin = "${uri.scheme}://${uri.authority}"
    return mapOf(
        "Referer" to url,
        "Origin" to origin,
        "Sec-Fetch-Mode" to "cors",
        "Sec-Fetch-Dest" to "empty",
        "Sec-Fetch-Site" to if (host == "Dailymotion") "same-site" else "cross-site",
        "Cache-Control" to "no-cache"
    )
}

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
private fun VideoPane(
    player: ExoPlayer, series: Series, episode: Episode, pending: Boolean, error: Boolean, listError: Boolean, premiumRequired: Boolean,
    server: Server?, externalError: Boolean, modifier: Modifier, fullscreen: Boolean, toggleFullscreen: () -> Unit,
    retry: () -> Unit, openHost: () -> Unit
) {
    Box(modifier.background(Color.Black), contentAlignment = Alignment.Center) {
        AndroidView(
            factory = { context ->
                PlayerView(context).apply {
                    useController = false
                    setEnableComposeSurfaceSyncWorkaround(true)
                }
            },
            modifier = Modifier.matchParentSize(),
            onRelease = { it.player = null },
            update = {
                if (it.player !== player) it.player = player
            }
        )
        if (!pending && !error) {
            PlaybackOverlay(player, series.title, episode.label, fullscreen, toggleFullscreen, Modifier.matchParentSize())
        } else {
            SeriesArt(series, wide = true, modifier = Modifier.matchParentSize())
            Box(Modifier.matchParentSize().background(Brush.verticalGradient(listOf(
                Ink.copy(alpha = .59f), Ink.copy(alpha = .94f)
            ))))
            Column(Modifier.padding(horizontal = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                if (pending) {
                    CircularProgressIndicator(Modifier.size(26.dp), color = Lime, strokeWidth = 2.dp)
                    Spacer(Modifier.height(12.dp))
                    Text(server?.host?.let { "Connecting to $it…" } ?: "Finding servers…", color = Paper)
                } else {
                    Text(if (premiumRequired) "Premium access required" else if (listError) "Couldn’t load servers" else "This stream is unavailable",
                        color = Paper, fontWeight = FontWeight.Bold, fontSize = 17.sp)
                    if (premiumRequired) Text("This title is restricted by the source website.", color = Dim, fontSize = 12.sp)
                    if (externalError) Text("No browser is available.", color = Dim, fontSize = 12.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(7.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (listError) Action("Retry", retry, icon = Mark.Refresh)
                        else {
                            Action("Retry", retry, icon = Mark.Refresh)
                            TextButton(openHost) {
                                Glyph(Mark.Open, Paper, 15.dp)
                                Spacer(Modifier.width(4.dp))
                                Text("Open host", color = Paper)
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ServerPicker(
    servers: List<Server>, selected: Server?, failed: Set<Server>, close: () -> Unit, use: (Server) -> Unit
) {
    ModalBottomSheet(onDismissRequest = close, containerColor = Panel) {
        Display("Choose a server", 36, Modifier.padding(start = 20.dp, end = 20.dp, bottom = 14.dp))
        LazyColumn(contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 20.dp)) {
            items(servers, key = { it.url + it.label }) { server ->
                ServerRow(server, server == selected, server in failed, tap = { use(server) })
                Spacer(Modifier.height(7.dp))
            }
        }
    }
}

@Composable
private fun ServerRow(server: Server, selected: Boolean, failed: Boolean, modifier: Modifier = Modifier, tap: () -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    Row(modifier.fillMaxWidth().clip(shape).background(Panel).clickable(role = Role.Button, onClick = tap)
        .border(1.dp, if (selected && !failed) Lime.copy(alpha = .71f) else Edge, shape)
        .padding(horizontal = 13.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(34.dp).background(Edge, RoundedCornerShape(8.dp)), contentAlignment = Alignment.Center) {
            Glyph(Mark.Servers, if (selected) Lime else Dim, 20.dp)
        }
        Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
            Text(server.label, color = Paper, fontWeight = FontWeight.Bold, maxLines = 2)
            Text(server.host + if (failed) " · Unavailable on last try" else "", color = Dim, fontSize = 12.sp)
        }
        Glyph(if (selected && !failed) Mark.Check else Mark.Arrow, if (selected && !failed) Lime else Dim, 18.dp)
    }
}


package org.dragie.donghua

import android.os.Bundle
import android.content.pm.ActivityInfo
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        PlaybackLog.init(applicationContext)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        )
        val model = ViewModelProvider(this, viewModelFactory {
            initializer {
                val library = Library(applicationContext)
                CatalogModel(library, CatalogSource(library.calendar))
            }
        })[CatalogModel::class.java]

        setContent {
            DragieTheme {
                val catalog by model.catalog.collectAsStateWithLifecycle()
                var showKey by rememberSaveable { mutableStateOf<String?>(null) }
                var episodeUrl by rememberSaveable { mutableStateOf<String?>(null) }
                var tab by rememberSaveable { mutableStateOf(HomeTab.Collection) }
                var searching by rememberSaveable { mutableStateOf(false) }
                val series = catalog.shows.firstOrNull { it.key == showKey }
                val episodes = catalog.episodes[series].orEmpty().filter { it.isReleased() }
                val playing = episodes.firstOrNull { it.url == episodeUrl }
                val lifecycle = LocalLifecycleOwner.current.lifecycle
                LaunchedEffect(model, lifecycle, playing != null) {
                    if (playing != null) return@LaunchedEffect
                    lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                        model.refresh()
                        while (isActive) {
                            delay(30_000)
                            model.refreshIfDue()
                        }
                    }
                }
                LaunchedEffect(playing == null) {
                    if (playing == null) requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_USER_PORTRAIT
                }

                fun open(show: Series, episode: Episode?) {
                    showKey = show.key
                    episodeUrl = episode?.url
                }

                BackHandler(enabled = series != null && playing == null) { showKey = null }
                BackHandler(enabled = searching && series == null) { searching = false }
                Box(Modifier.fillMaxSize().background(Ink)) {
                    when {
                        series != null && playing != null -> WatchScreen(
                            series, playing, episodes, model,
                            back = { episodeUrl = null },
                            play = { episodeUrl = it.url }
                        )
                        series != null -> SeriesScreen(series, episodes, catalog, model::refresh, { showKey = null },
                            { episodeUrl = it.url })
                        searching -> AddShowScreen(catalog, model.source, model::add,
                            open = { showKey = it.key; episodeUrl = null }, back = { searching = false })
                        else -> HomeScreen(catalog, tab, { tab = it }, model::refresh,
                            add = { searching = true }, remove = model::remove, open = ::open)
                    }
                }
            }
        }
    }
}

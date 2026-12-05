package org.dragie.donghua

import androidx.compose.foundation.background
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

private sealed interface SearchState {
    data object Idle : SearchState
    data object Loading : SearchState
    data class Done(val results: List<ShowResult>) : SearchState
    data object Failed : SearchState
}

/** Searches the site for a donghua and adds it to the collection. */
@Composable
internal fun AddShowScreen(
    catalog: Catalog,
    source: CatalogSource,
    add: (ShowResult) -> Unit,
    open: (Series) -> Unit,
    back: () -> Unit,
    dismissRestricted: () -> Unit
) {
    var query by rememberSaveable { mutableStateOf("") }
    var attempt by remember { mutableIntStateOf(0) }
    var state by remember { mutableStateOf<SearchState>(SearchState.Idle) }
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val links = LocalUriHandler.current
    var browserError by remember { mutableStateOf(false) }
    catalog.restrictedAddition?.let { result ->
        AlertDialog(
            onDismissRequest = { browserError = false; dismissRestricted() },
            icon = { Glyph(Mark.Open, Lime, 24.dp) },
            title = { Text("Watch on the website") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("${result.title} requires premium access on Lucifer Donghua and can’t be added to this app.")
                    Text("Watch it on the website using your website account.")
                    if (browserError) Text("Couldn’t open your browser. Please try again.", color = Lime)
                }
            },
            confirmButton = {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Button(
                        onClick = { browserError = false; dismissRestricted() },
                        modifier = Modifier.weight(1f).height(48.dp),
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, Dim.copy(alpha = .55f)),
                        colors = ButtonDefaults.buttonColors(containerColor = Ink, contentColor = Paper),
                        contentPadding = PaddingValues(horizontal = 12.dp)
                    ) { Text("Close", fontWeight = FontWeight.Bold) }
                    Action("Watch on website", {
                        try {
                            links.openUri("${CatalogSource.ROOT}/anime/${result.slug}/")
                            browserError = false
                            dismissRestricted()
                        } catch (_: Exception) { browserError = true }
                    }, modifier = Modifier.height(48.dp), icon = Mark.Open)
                }
            },
            containerColor = Panel, titleContentColor = Paper, textContentColor = Dim
        )
    }
    LaunchedEffect(Unit) { focus.requestFocus() }
    LaunchedEffect(query, attempt) {
        val text = query.trim()
        if (text.length < 2) { state = SearchState.Idle; return@LaunchedEffect }
        delay(450)
        state = SearchState.Loading
        state = try {
            SearchState.Done(source.search(text))
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            SearchState.Failed
        }
    }

    Column(Modifier.fillMaxSize().statusBarsPadding().windowInsetsPadding(
        WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom)
    ).imePadding(), horizontalAlignment = Alignment.CenterHorizontally) {
        Column(Modifier.widthIn(max = 730.dp).fillMaxWidth()) {
            Row(Modifier.fillMaxWidth().height(61.dp).padding(start = 13.dp, end = 13.dp),
                verticalAlignment = Alignment.CenterVertically) {
                RoundAction(Mark.Back, "Back to collection", back)
                Spacer(Modifier.width(8.dp))
                Display("Add a show", 30)
            }
            OutlinedTextField(query, { query = it },
                Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 4.dp).focusRequester(focus),
                leadingIcon = { Glyph(Mark.Search, Dim, 19.dp) },
                trailingIcon = if (query.isNotEmpty()) { { RoundAction(Mark.Close, "Clear search", { query = "" }) } } else null,
                placeholder = { Text("Search luciferdonghua.in", color = Dim) }, singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { keyboard?.hide() }),
                shape = RoundedCornerShape(12.dp))
            Box(Modifier.weight(1f).fillMaxWidth()) {
                when (val current = state) {
                    SearchState.Idle -> Message("Type a donghua's name, in English or pinyin.")
                    SearchState.Loading -> Box(Modifier.fillMaxWidth().padding(top = 40.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(Modifier.size(26.dp), color = Lime, strokeWidth = 2.dp)
                    }
                    SearchState.Failed -> Column(Modifier.padding(20.dp)) {
                        Text("Couldn’t reach the site.", color = Paper, fontWeight = FontWeight.Bold)
                        TextButton({ attempt++ }, contentPadding = PaddingValues(0.dp)) { Text("Try again", color = Lime) }
                    }
                    is SearchState.Done -> if (current.results.isEmpty()) Message("No shows found for “${query.trim()}”.")
                    else LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 10.dp, bottom = 20.dp)) {
                        items(current.results, key = { it.slug }) { result ->
                            val added = catalog.shows.firstOrNull { it.slug == result.slug }
                            ResultRow(result, added != null, catalog.adding[result.slug],
                                add = { add(result) }, open = { added?.let(open) })
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Message(text: String) {
    Text(text, Modifier.padding(20.dp), color = Dim)
}

@Composable
private fun ResultRow(result: ShowResult, added: Boolean, adding: AddState?, add: () -> Unit, open: () -> Unit) {
    val shape = RoundedCornerShape(13.dp)
    Row(Modifier.fillMaxWidth().padding(bottom = 9.dp).clip(shape).background(Panel)
        .clickable(enabled = added, role = Role.Button, onClickLabel = "Open ${result.title}", onClick = open)
        .border(1.dp, if (added) Lime.copy(alpha = .45f) else Edge, shape).padding(9.dp),
        verticalAlignment = Alignment.CenterVertically) {
        RemoteImage(result.poster, Modifier.width(58.dp).aspectRatio(.72f).clip(RoundedCornerShape(8.dp)))
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(result.title, color = Paper, fontWeight = FontWeight.Bold, maxLines = 3, overflow = TextOverflow.Ellipsis,
                lineHeight = 19.sp)
            val details = listOf(result.kind, result.status).filter { it.isNotBlank() }.joinToString(" · ")
            if (details.isNotEmpty()) Text(details, color = Dim, fontSize = 12.sp)
            if (adding == AddState.Failed) Text("Couldn’t add it. Try again.", color = Lime, fontSize = 12.sp)
        }
        when {
            added -> Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(end = 6.dp)) {
                Glyph(Mark.Check, Lime, 18.dp)
                Spacer(Modifier.width(4.dp))
                Text("Added", color = Lime, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            }
            adding == AddState.Adding -> Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(Modifier.size(18.dp), color = Lime, strokeWidth = 1.7.dp)
            }
            else -> RoundAction(Mark.Plus, "Add ${result.title}", add)
        }
    }
}

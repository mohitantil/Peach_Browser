package com.example.peachbrowser.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.peachbrowser.webview.PageFinder
import kotlinx.coroutines.delay

@Composable
internal fun FindBar(finder: PageFinder, onClose: () -> Unit) {
    val focus = remember { FocusRequester() }
    var query by remember { mutableStateOf("") }
    var count by remember { mutableIntStateOf(0) }
    var position by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) { focus.requestFocus() }
    DisposableEffect(finder) { onDispose { finder.clear() } }
    LaunchedEffect(finder, query) {
        finder.clear()
        position = 0
        count = 0
        val text = query
        if (text.isBlank()) return@LaunchedEffect
        delay(150)
        finder.search(text) { index, total ->
            if (query == text) {
                position = index
                count = total
            }
        }
    }

    Surface(shadowElevation = 4.dp) {
        Row(
            modifier = Modifier.fillMaxWidth()
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier.weight(1f).focusRequester(focus),
                singleLine = true,
                placeholder = { Text("Find in page", maxLines = 1) },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { if (count > 0) finder.next(true) })
            )
            if (query.isNotBlank()) {
                Text("$position/$count", fontSize = 12.sp, modifier = Modifier.padding(start = 6.dp))
            }
            IconButton(onClick = { finder.next(false) }, enabled = count > 0) {
                Text("↑", fontSize = 22.sp, modifier = Modifier.semantics { contentDescription = "Previous match" })
            }
            IconButton(onClick = { finder.next(true) }, enabled = count > 0) {
                Text("↓", fontSize = 22.sp, modifier = Modifier.semantics { contentDescription = "Next match" })
            }
            IconButton(onClick = onClose) {
                Text("×", fontSize = 22.sp, modifier = Modifier.semantics { contentDescription = "Close find" })
            }
        }
    }
}

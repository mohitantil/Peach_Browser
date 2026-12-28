package com.example.peachbrowser.ui.screens.bookmarks

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.peachbrowser.presentation.mvi.BookmarkEntry
import com.example.peachbrowser.ui.theme.PeachColors
import com.example.peachbrowser.util.UrlSanitizer

@Composable
internal fun BookmarkRow(
    title: String,
    subtitle: String,
    onOpen: () -> Unit,
    onDelete: (() -> Unit)? = null
) {
    Surface(
        onClick = onOpen,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = PeachColors.Surface,
        shadowElevation = 1.dp
    ) {
        Row(
            modifier = Modifier.padding(start = 14.dp, end = 10.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(shape = CircleShape, color = PeachColors.AccentSoft, modifier = Modifier.size(38.dp)) {
                Box(contentAlignment = Alignment.Center) {
                    Text("★", Modifier.clearAndSetSemantics {}, fontSize = 16.sp, color = PeachColors.Accent)
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    title, color = PeachColors.Ink, fontWeight = FontWeight.SemiBold,
                    fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis
                )
                if (subtitle != title) {
                    Text(
                        subtitle, color = PeachColors.Muted, fontSize = 12.sp,
                        maxLines = 1, overflow = TextOverflow.Ellipsis
                    )
                }
            }
            if (onDelete != null) {
                IconButton(onClick = onDelete) {
                    Text(
                        "✕", Modifier.clearAndSetSemantics { contentDescription = "Delete bookmark $title" },
                        color = PeachColors.Muted, fontSize = 14.sp
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BookmarksScreen(
    bookmarks: List<BookmarkEntry>,
    currentUrl: String = "",
    currentTitle: String = "",
    onOpenUrl: (String) -> Unit,
    onSaveBookmark: (url: String, title: String) -> Unit,
    onDeleteBookmark: (id: Long) -> Unit,
    onNavigateBack: () -> Unit
) {
    var showAddDialog by remember { mutableStateOf(false) }
    var newTitle by remember { mutableStateOf(currentTitle) }
    var newUrl by remember { mutableStateOf(currentUrl) }
    var urlError by remember { mutableStateOf<String?>(null) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        "Bookmarks",
                        fontFamily = FontFamily.SansSerif,
                        fontWeight = FontWeight.Bold,
                        color = PeachColors.Ink
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Text(
                            "←", Modifier.clearAndSetSemantics { contentDescription = "Back" },
                            fontSize = 22.sp, color = PeachColors.Accent, fontWeight = FontWeight.Bold
                        )
                    }
                },
                actions = {
                    IconButton(onClick = {
                        newTitle = if (currentUrl.isBlank()) "" else currentTitle
                        newUrl = currentUrl
                        urlError = null
                        showAddDialog = true
                    }) {
                        Text(
                            "+", Modifier.clearAndSetSemantics { contentDescription = "Add bookmark" },
                            fontSize = 24.sp, color = PeachColors.Accent, fontWeight = FontWeight.Bold
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = PeachColors.Surface)
            )
        },
        containerColor = PeachColors.Background
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp)
        ) {
            if (bookmarks.isEmpty()) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("☆", fontSize = 42.sp, color = PeachColors.Muted)
                        Spacer(modifier = Modifier.height(10.dp))
                        Text(
                            text = "No bookmarks yet",
                            color = PeachColors.Muted,
                            fontFamily = FontFamily.SansSerif,
                            fontSize = 15.sp
                        )
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    contentPadding = PaddingValues(top = 16.dp, bottom = 32.dp)
                ) {
                    items(bookmarks, key = { it.id }) { item ->
                        BookmarkRow(
                            title = item.title.ifBlank { item.url },
                            subtitle = item.url,
                            onOpen = { onOpenUrl(item.url) },
                            onDelete = { onDeleteBookmark(item.id) }
                        )
                    }
                }
            }

            if (showAddDialog) {
                AlertDialog(
                    onDismissRequest = { showAddDialog = false },
                    title = {
                        Text("Add Bookmark", fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Bold)
                    },
                    text = {
                        Column {
                            OutlinedTextField(
                                value = newTitle,
                                onValueChange = { newTitle = it },
                                label = { Text("Title") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            OutlinedTextField(
                                value = newUrl,
                                onValueChange = {
                                    newUrl = it
                                    urlError = null
                                },
                                label = { Text("URL") },
                                isError = urlError != null,
                                supportingText = urlError?.let { msg -> { Text(msg) } },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    },
                    confirmButton = {
                        Button(
                            onClick = {
                                val trimmedUrl = newUrl.trim()
                                val isUnsafeScheme = UrlSanitizer.isUnsafeScheme(trimmedUrl)
                                when {
                                    trimmedUrl.isBlank() -> urlError = "Enter a valid URL"
                                    isUnsafeScheme -> urlError = "Unsupported URL scheme"
                                    else -> {
                                        onSaveBookmark(trimmedUrl, newTitle)
                                        showAddDialog = false
                                    }
                                }
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = PeachColors.Accent)
                        ) {
                            Text("Save", color = Color.White)
                        }
                    },
                    dismissButton = {
                        TextButton(onClick = { showAddDialog = false }) {
                            Text("Cancel", color = PeachColors.Muted)
                        }
                    }
                )
            }
        }
    }
}

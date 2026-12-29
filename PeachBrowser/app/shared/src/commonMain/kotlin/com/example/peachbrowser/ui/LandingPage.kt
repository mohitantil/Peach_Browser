package com.example.peachbrowser.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import com.example.peachbrowser.domain.model.Tab
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.peachbrowser.presentation.mvi.BookmarkEntry
import com.example.peachbrowser.presentation.mvi.BrowserIntent
import com.example.peachbrowser.presentation.mvi.QuickLink
import com.example.peachbrowser.presentation.mvi.addressIntent
import com.example.peachbrowser.ui.screens.bookmarks.BookmarkRow
import com.example.peachbrowser.ui.theme.PeachColors
import com.example.peachbrowser.util.UrlSanitizer
import org.jetbrains.compose.resources.painterResource
import peachbrowser.app.shared.generated.resources.*

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LandingPage(
    searchEngine: String = "DuckDuckGo",
    isFocusMode: Boolean = false,
    isPrivateMode: Boolean = false,
    quickLinks: List<QuickLink> = listOf(
        QuickLink("DuckDuckGo", "duckduckgo.com", "🔍"),
        QuickLink("YouTube", "youtube.com", "▶️"),
        QuickLink("Wikipedia", "wikipedia.org", "🌐"),
        QuickLink("Reddit", "reddit.com", "💬")
    ),
    tabs: List<Tab> = emptyList(),
    activeId: String = "",
    bookmarks: List<BookmarkEntry>,
    onManageBookmarks: () -> Unit,
    onNavigate: (BrowserIntent) -> Unit,
    modifier: Modifier = Modifier
) {
    var searching by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var removeLink by remember { mutableStateOf<QuickLink?>(null) }
    var showAddSiteDialog by remember { mutableStateOf(false) }
    var newSiteName by remember { mutableStateOf("") }
    var newSiteUrl by remember { mutableStateOf("") }
    val showSavedSites = !isFocusMode && !isPrivateMode

    val dark = PeachColors.isDark
    val pastelColors = remember(dark) {
        if (dark) listOf(
            Color(0xFF492E22), Color(0xFF46242D), Color(0xFF1E392B),
            Color(0xFF342953), Color(0xFF15383F), Color(0xFF42351E)
        ) else
        listOf(
            Color(0xFFFFF0E5),
            Color(0xFFFFE5E5),
            Color(0xFFE8F5E9),
            Color(0xFFEDE7F6),
            Color(0xFFE0F7FA),
            Color(0xFFFFF8E1)
        )
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(PeachColors.Background)
    ) {
        LazyVerticalGrid(
            columns = GridCells.Adaptive(66.dp),
            contentPadding = PaddingValues(horizontal = 24.dp, vertical = 20.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            modifier = Modifier.fillMaxSize()
        ) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Spacer(modifier = Modifier.height(20.dp))

                    // Logo / Branding
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(bottom = 36.dp)
                    ) {
                        Image(
                            painter = painterResource(Res.drawable.peach_hero),
                            contentDescription = "Peach Mascot",
                            modifier = Modifier
                                .size(52.dp)
                                .clip(CircleShape),
                            contentScale = ContentScale.Crop
                        )
                        Spacer(modifier = Modifier.width(14.dp))
                        Column {
                            Text(
                                text = "Peach Browser",
                                color = PeachColors.Ink,
                                fontSize = 26.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = FontFamily.SansSerif
                            )
                            Text(
                                text = when {
                                    isPrivateMode && isFocusMode -> "Private browsing • Focus mode"
                                    isPrivateMode -> "Private browsing"
                                    isFocusMode -> "Focus mode"
                                    else -> com.example.peachbrowser.util.SearchEngine.fromName(searchEngine).displayName
                                },
                                color = PeachColors.Accent,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                fontFamily = FontFamily.SansSerif
                            )
                        }
                    }

                    // Center Search Bar
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        modifier = Modifier
                            .fillMaxWidth()
                            .onFocusChanged { searching = it.isFocused }
                            .heightIn(min = 56.dp),
                        placeholder = {
                            Text("Search the web or type a URL", color = PeachColors.Muted, fontFamily = FontFamily.SansSerif, fontSize = 14.sp)
                        },
                        leadingIcon = {
                            Text("🔍", fontSize = 16.sp, modifier = Modifier.padding(start = 12.dp))
                        },
                        shape = CircleShape,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = PeachColors.Accent,
                            unfocusedBorderColor = PeachColors.Border,
                            focusedContainerColor = PeachColors.Surface,
                            unfocusedContainerColor = PeachColors.Surface,
                            focusedTextColor = PeachColors.Ink,
                            unfocusedTextColor = PeachColors.Ink
                        ),
                        singleLine = true,
                        keyboardActions = androidx.compose.foundation.text.KeyboardActions(
                            onDone = {
                                addressIntent(searchQuery)?.let(onNavigate)
                            }
                        )
                    )

                    if (searching) {
                        LocalMatches(searchQuery, tabs, activeId, bookmarks, isPrivateMode, onNavigate)
                    }

                    if (isPrivateMode) {
                        Text(
                            "Private tabs leave no Peach history. Saved bookmarks and files stay on this device.",
                            modifier = Modifier.padding(top = 16.dp, start = 12.dp, end = 12.dp),
                            style = MaterialTheme.typography.bodyMedium,
                            textAlign = TextAlign.Center,
                            color = PeachColors.Accent
                        )
                    }
                    if (!showSavedSites) return@Column

                    Spacer(modifier = Modifier.height(36.dp))

                    // Quick links
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Quick Access",
                            color = PeachColors.Ink,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.SansSerif
                        )
                        Text(
                            text = "+ Add Site",
                            color = PeachColors.Accent,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            fontFamily = FontFamily.SansSerif,
                            modifier = Modifier.clickable {
                                newSiteName = ""
                                newSiteUrl = ""
                                showAddSiteDialog = true
                            }
                        )
                    }

                }
            }
            if (showSavedSites) {
                items(quickLinks, key = { it.url }) { link ->
                    val colorIndex = (link.title.hashCode() and 0x7FFFFFFF) % pastelColors.size
                    QuickLinkTile(
                        title = link.title,
                        emoji = link.iconEmoji,
                        bgColor = pastelColors[colorIndex],
                        onRemove = { removeLink = link },
                        onClick = { onNavigate(BrowserIntent.LoadUrl(link.url)) }
                    )
                }

                item(key = "bookmarks-header", span = { GridItemSpan(maxLineSpan) }) {
                    Column(Modifier.fillMaxWidth().padding(start = 4.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                "Bookmarks",
                                modifier = Modifier.weight(1f),
                                color = PeachColors.Ink,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Bold
                            )
                            TextButton(onClick = onManageBookmarks) {
                                Text("Manage", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                        if (bookmarks.isEmpty()) {
                            Text(
                                "Open a page and choose “Bookmark Page” from the menu to save it here.",
                                color = PeachColors.Muted,
                                style = MaterialTheme.typography.bodyMedium
                            )
                        }
                    }
                }
                items(
                    bookmarks,
                    key = { "bookmark-${it.id}" },
                    span = { GridItemSpan(maxLineSpan) }
                ) { bookmark ->
                    val host = UrlSanitizer.extractRawHost(bookmark.url).ifBlank { bookmark.url }
                    BookmarkRow(
                        title = bookmark.title.takeUnless { it.isBlank() || it == bookmark.url } ?: host,
                        subtitle = host,
                        onOpen = { onNavigate(BrowserIntent.LoadUrl(bookmark.url)) }
                    )
                }
            }
        }

        removeLink?.let { link ->
            AlertDialog(
                onDismissRequest = { removeLink = null },
                title = { Text("Remove shortcut?") },
                text = { Text(link.title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                confirmButton = {
                    TextButton(onClick = {
                        onNavigate(BrowserIntent.RemoveQuickLink(link.url))
                        removeLink = null
                    }) { Text("Remove") }
                },
                dismissButton = { TextButton(onClick = { removeLink = null }) { Text("Cancel") } }
            )
        }
        if (showAddSiteDialog) {
            AlertDialog(
                onDismissRequest = { showAddSiteDialog = false },
                title = {
                    Text("Add Quick Link", fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Bold)
                },
                text = {
                    Column {
                        OutlinedTextField(
                            value = newSiteName,
                            onValueChange = { newSiteName = it },
                            label = { Text("Site Name") },
                            placeholder = { Text("e.g. GitHub") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        OutlinedTextField(
                            value = newSiteUrl,
                            onValueChange = { newSiteUrl = it },
                            label = { Text("Site URL") },
                            placeholder = { Text("e.g. github.com") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                },
                confirmButton = {
                    Button(
                        onClick = {
                            if (newSiteUrl.isNotBlank()) {
                                onNavigate(
                                    BrowserIntent.AddQuickLink(
                                        title = newSiteName.ifBlank { newSiteUrl },
                                        url = newSiteUrl
                                    )
                                )
                            }
                            showAddSiteDialog = false
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = PeachColors.Accent)
                    ) {
                        Text("Add", color = PeachColors.OnAccent)
                    }
                },
                dismissButton = {
                    TextButton(onClick = { showAddSiteDialog = false }) {
                        Text("Cancel", color = PeachColors.Muted)
                    }
                }
            )
        }
    }
}

@Composable
fun QuickLinkTile(
    title: String,
    emoji: String,
    bgColor: Color,
    onRemove: () -> Unit,
    onClick: () -> Unit
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.combinedClickable(onClick = onClick, onLongClick = onRemove, onLongClickLabel = "Remove shortcut")
    ) {
        Surface(
            modifier = Modifier.size(64.dp),
            shape = RoundedCornerShape(16.dp),
            color = bgColor,
            shadowElevation = 2.dp
        ) {
            Box(contentAlignment = Alignment.Center) {
                Text(text = emoji, fontSize = 26.sp)
            }
        }
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = title,
            color = PeachColors.Ink, // High contrast dark charcoal
            fontSize = 11.sp,
            fontFamily = FontFamily.SansSerif,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

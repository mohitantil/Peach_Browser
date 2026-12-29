package com.example.peachbrowser.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.peachbrowser.domain.model.Tab
import com.example.peachbrowser.presentation.mvi.BookmarkEntry
import com.example.peachbrowser.presentation.mvi.BrowserIntent
import com.example.peachbrowser.presentation.mvi.localSuggestions
import com.example.peachbrowser.ui.theme.PeachColors

@Composable
internal fun LocalMatches(
    query: String, tabs: List<Tab>, activeId: String, bookmarks: List<BookmarkEntry>,
    privateMode: Boolean, onPick: (BrowserIntent) -> Unit
) {
    val matches = remember(query, tabs, activeId, bookmarks, privateMode) {
        localSuggestions(query, tabs, activeId, bookmarks, privateMode)
    }
    if (matches.isEmpty()) return
    Surface(color = PeachColors.Surface) {
        Column(Modifier.fillMaxWidth().heightIn(max = 214.dp).verticalScroll(rememberScrollState())) {
            matches.forEach { row ->
                val switch = row.action is BrowserIntent.SwitchTab
                Row(Modifier.fillMaxWidth().clickable { onPick(row.action) }.padding(12.dp, 8.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(row.title, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = PeachColors.Ink,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(row.host, fontSize = 12.sp, color = PeachColors.Muted, maxLines = 1,
                            overflow = TextOverflow.Ellipsis)
                    }
                    Spacer(Modifier.width(10.dp))
                    Text(if (switch) "Switch tab" else "Bookmark", color = PeachColors.Accent, fontSize = 12.sp)
                }
            }
        }
    }
}

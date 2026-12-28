package com.example.peachbrowser.ui.screens.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.peachbrowser.presentation.mvi.BrowserIntent
import com.example.peachbrowser.presentation.mvi.DEFAULT_SITE_EXCEPTIONS
import com.example.peachbrowser.ui.theme.PeachColors

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    isFocusMode: Boolean = false,
    isBackgroundPlayEnabled: Boolean = true,
    isAdBlockEnabled: Boolean = true,
    isPrivateMode: Boolean = false,
    isClearSessionOnExitEnabled: Boolean = true,
    isTrackingProtectionEnabled: Boolean = true,
    portalLookupEnabled: Boolean? = null,
    isFarblingEnabled: Boolean = true,
    isDeAmpEnabled: Boolean = true,
    searchEngine: String = "DuckDuckGo",
    siteExceptions: Set<String> = DEFAULT_SITE_EXCEPTIONS,
    onIntent: (BrowserIntent) -> Unit,
    onNavigateBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    var confirmClear by remember { mutableStateOf(false) }
    var showDataClearedSnackbar by remember { mutableStateOf(false) }
    var showAddExceptionDialog by remember { mutableStateOf(false) }
    var showPrivacyPolicyDialog by remember { mutableStateOf(false) }
    var newExceptionDomain by remember { mutableStateOf("") }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Settings", fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Bold, color = Color(0xFF1E1E2E)) },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Text("←", fontSize = 22.sp, color = Color(0xFF7E57C2), fontWeight = FontWeight.Bold)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.White)
            )
        },
        containerColor = Color(0xFFFAFAFA),
        modifier = modifier.fillMaxSize()
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .padding(16.dp)
                .verticalScroll(rememberScrollState())
        ) {
            // Section 1: Privacy & Ephemeral Browsing
            Text(
                text = "Privacy & Data Protection",
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                color = Color(0xFF7E57C2),
                fontFamily = FontFamily.SansSerif,
                modifier = Modifier.padding(bottom = 8.dp)
            )

            Surface(
                shape = RoundedCornerShape(16.dp),
                color = Color.White,
                shadowElevation = 2.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column {
                    SettingsToggleRow(
                        title = "Clear Session on Exit",
                        subtitle = "Keep new history and download records in memory only. Closing Peach clears tabs, cookies, site data and cache. Saved files and bookmarks stay.",
                        checked = isClearSessionOnExitEnabled,
                        onCheckedChange = { onIntent(BrowserIntent.ToggleClearSessionOnExit(it)) }
                    )
                    HorizontalDivider(color = Color(0xFFF2F2F2))
                    SettingsToggleRow(
                        title = "Privacy Shield",
                        subtitle = "Filter known ads and trackers and limit third-party cookies. Some ads may still appear.",
                        checked = isAdBlockEnabled,
                        onCheckedChange = { onIntent(BrowserIntent.ToggleAdBlock(it)) }
                    )
                    HorizontalDivider(color = Color(0xFFF2F2F2))
                    if (portalLookupEnabled != null) {
                        SettingsToggleRow(
                            title = "Check exam portal lookalikes",
                            subtitle = "On suspicious sign-in pages, ask DuckDuckGo about the exam authority by name. Private tabs use local checks only.",
                            checked = portalLookupEnabled,
                            onCheckedChange = { onIntent(BrowserIntent.TogglePortalLookup(it)) }
                        )
                        HorizontalDivider(color = Color(0xFFF2F2F2))
                    }
                    SettingsToggleRow(
                        title = "Strip Tracking Parameters",
                        subtitle = "Removes tracking query keys such as utm_*, fbclid, gclid, and si.",
                        checked = isTrackingProtectionEnabled,
                        onCheckedChange = { onIntent(BrowserIntent.ToggleTrackingProtection(it)) }
                    )
                    HorizontalDivider(color = Color(0xFFF2F2F2))
                    SettingsToggleRow(
                        title = "Fingerprint Protection",
                        subtitle = "Adds per-session noise to Canvas and AudioBuffer reads.",
                        checked = isFarblingEnabled,
                        onCheckedChange = { onIntent(BrowserIntent.ToggleFarbling(it)) }
                    )
                    HorizontalDivider(color = Color(0xFFF2F2F2))
                    SettingsToggleRow(
                        title = "Unwrap AMP Links",
                        subtitle = "Opens canonical publisher URLs directly.",
                        checked = isDeAmpEnabled,
                        onCheckedChange = { onIntent(BrowserIntent.ToggleDeAmp(it)) }
                    )
                    HorizontalDivider(color = Color(0xFFF2F2F2))
                    SettingsToggleRow(
                        title = "Private Mode",
                        subtitle = "Disables history recording and blocks third-party cookies.",
                        checked = isPrivateMode,
                        onCheckedChange = { onIntent(BrowserIntent.TogglePrivateMode(it)) }
                    )
                    HorizontalDivider(color = Color(0xFFF2F2F2))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                confirmClear = true
                            }
                            .padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Clear Browsing Data Now", fontSize = 15.sp, fontWeight = FontWeight.Medium, color = Color(0xFFD32F2F), fontFamily = FontFamily.SansSerif)
                            Text("Clear history, cookies, cache and the download list.", fontSize = 12.sp, color = Color(0xFF757575), fontFamily = FontFamily.SansSerif)
                        }
                        Text("🗑️", fontSize = 18.sp)
                    }
                }
            }

            if (showDataClearedSnackbar) {
                Spacer(modifier = Modifier.height(8.dp))
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = Color(0xFFE8F5E9),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "Tabs closed. Browsing data cleanup requested.",
                        color = Color(0xFF2E7D32),
                        fontSize = 12.sp,
                        fontFamily = FontFamily.SansSerif,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(10.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(20.dp))

            // Section 2: Site Exceptions (Compatibility Mode)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Site Exceptions (Compatibility Mode)",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFF7E57C2),
                    fontFamily = FontFamily.SansSerif
                )
                Text(
                    text = "Reset Defaults",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Color(0xFF5E35B1),
                    fontFamily = FontFamily.SansSerif,
                    modifier = Modifier.clickable {
                        onIntent(BrowserIntent.ResetDefaultSiteExceptions)
                    }
                )
            }

            Surface(
                shape = RoundedCornerShape(16.dp),
                color = Color.White,
                shadowElevation = 2.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = "Peach handles sign-in redirects automatically. Sites you add here skip ad and fingerprint protection. Your cookie settings still apply.",
                        fontSize = 12.sp,
                        color = Color(0xFF757575),
                        fontFamily = FontFamily.SansSerif
                    )
                    Spacer(modifier = Modifier.height(12.dp))

                    val sortedDomains = remember(siteExceptions) { siteExceptions.sorted() }
                    sortedDomains.forEach { domain ->
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = Color(0xFFF7F3FC),
                            border = BorderStroke(1.dp, Color(0xFFE2D6F5)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 3.dp)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text("⚡", fontSize = 14.sp)
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = domain,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = Color(0xFF1E1E2E),
                                        fontFamily = FontFamily.SansSerif
                                    )
                                }
                                Surface(
                                    shape = CircleShape,
                                    color = Color(0xFFEDE7F6),
                                    modifier = Modifier
                                        .size(26.dp)
                                        .clip(CircleShape)
                                        .clickable { onIntent(BrowserIntent.RemoveSiteException(domain)) }
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Text("✕", fontSize = 11.sp, color = Color(0xFF5E35B1), fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    OutlinedButton(
                        onClick = {
                            newExceptionDomain = ""
                            showAddExceptionDialog = true
                        },
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, Color(0xFF7E57C2)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "+ Add Domain Exception",
                            color = Color(0xFF7E57C2),
                            fontFamily = FontFamily.SansSerif,
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(20.dp))

            Surface(shape = RoundedCornerShape(16.dp), color = Color.White, modifier = Modifier.fillMaxWidth()) {
                SettingsToggleRow(
                    title = "Focus mode",
                    subtitle = "Hide Home shortcuts, bookmarks and the floating media button. Active timers stay visible.",
                    checked = isFocusMode,
                    onCheckedChange = { onIntent(BrowserIntent.ToggleFocusMode(it)) }
                )
            }
            Spacer(modifier = Modifier.height(20.dp))

            // Section 3: Playback
            Text(
                text = "Media Playback",
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                color = Color(0xFF7E57C2),
                fontFamily = FontFamily.SansSerif,
                modifier = Modifier.padding(bottom = 8.dp)
            )

            Surface(
                shape = RoundedCornerShape(16.dp),
                color = Color.White,
                shadowElevation = 2.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                SettingsToggleRow(
                    title = "Background playback",
                    subtitle = "Keep playing media when you switch apps or lock your screen. Some sites limit playback.",
                    checked = isBackgroundPlayEnabled,
                    onCheckedChange = { onIntent(BrowserIntent.ToggleBackgroundPlay(it)) }
                )
            }

            Spacer(modifier = Modifier.height(20.dp))

            // Section 4: Search Engine
            Text(
                text = "Default Search Engine",
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                color = Color(0xFF7E57C2),
                fontFamily = FontFamily.SansSerif,
                modifier = Modifier.padding(bottom = 8.dp)
            )

            Surface(
                shape = RoundedCornerShape(16.dp),
                color = Color.White,
                shadowElevation = 2.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column {
                    val currentEngine = com.example.peachbrowser.util.SearchEngine.fromName(searchEngine)
                    com.example.peachbrowser.util.SearchEngine.entries.forEachIndexed { index, engine ->
                        val isSelected = currentEngine == engine
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onIntent(BrowserIntent.SetSearchEngine(engine.id)) }
                                .background(if (isSelected) Color(0xFFF7F3FC) else Color.White)
                                .padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.weight(1f)
                            ) {
                                Text(engine.iconEmoji, fontSize = 20.sp)
                                Spacer(modifier = Modifier.width(12.dp))
                                Column {
                                    Text(
                                        text = engine.displayName,
                                        fontSize = 15.sp,
                                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                        color = if (isSelected) Color(0xFF7E57C2) else Color(0xFF1E1E2E),
                                        fontFamily = FontFamily.SansSerif
                                    )
                                    Spacer(modifier = Modifier.height(2.dp))
                                    Text(
                                        text = engine.description,
                                        fontSize = 12.sp,
                                        color = Color(0xFF757575),
                                        fontFamily = FontFamily.SansSerif
                                    )
                                }
                            }
                            RadioButton(
                                selected = isSelected,
                                onClick = { onIntent(BrowserIntent.SetSearchEngine(engine.id)) },
                                colors = RadioButtonDefaults.colors(
                                    selectedColor = Color(0xFF7E57C2),
                                    unselectedColor = Color(0xFFBDBDBD)
                                )
                            )
                        }
                        if (index < com.example.peachbrowser.util.SearchEngine.entries.size - 1) {
                            HorizontalDivider(color = Color(0xFFF2F2F2))
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(20.dp))

            // Section 5: Privacy Policy & Data Safety
            Text(
                text = "Privacy Policy & Data Safety",
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                color = PeachColors.Accent,
                fontFamily = FontFamily.SansSerif,
                modifier = Modifier.padding(bottom = 8.dp)
            )

            Surface(
                shape = RoundedCornerShape(16.dp),
                color = PeachColors.Surface,
                shadowElevation = 2.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { showPrivacyPolicyDialog = true }
                        .padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Privacy Policy & Data Safety",
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Medium,
                            color = PeachColors.Ink,
                            fontFamily = FontFamily.SansSerif
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = "How Peach handles your information and how to clear it.",
                            fontSize = 12.sp,
                            color = PeachColors.Muted,
                            fontFamily = FontFamily.SansSerif
                        )
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    Text(
                        text = "›",
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold,
                        color = PeachColors.Accent,
                        fontFamily = FontFamily.SansSerif
                    )
                }
            }

            Spacer(modifier = Modifier.height(32.dp))
        }

        if (confirmClear) {
            AlertDialog(
                onDismissRequest = { confirmClear = false },
                title = { Text("Clear browsing data?") },
                text = { Text("This closes all tabs and clears history, cookies, cache, site overrides and download records. Bookmarks, shortcuts and downloaded files stay on your device.") },
                confirmButton = {
                    TextButton(onClick = {
                        confirmClear = false
                        onIntent(BrowserIntent.ClearAllBrowsingData)
                        showDataClearedSnackbar = true
                    }) { Text("Clear data") }
                },
                dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Cancel") } }
            )
        }

        if (showPrivacyPolicyDialog) {
            AlertDialog(
                onDismissRequest = { showPrivacyPolicyDialog = false },
                containerColor = PeachColors.Surface,
                title = {
                    Text(
                        text = "Privacy Policy & Data Safety",
                        fontFamily = FontFamily.SansSerif,
                        fontWeight = FontWeight.Bold,
                        color = PeachColors.Ink
                    )
                },
                text = {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 400.dp)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        PrivacyPolicySection(
                            heading = "About Peach Browser",
                            body = "Peach Browser for Android is developed by mohitantil. No Peach account is required. Peach includes no developer-served ads, advertising SDK, analytics SDK or publisher-operated history service. Peach does not sell browsing data."
                        )
                        PrivacyPolicySection(
                            heading = "Browsing and search",
                            body = "Sites and your chosen search provider receive requests including your IP address, browser details, search terms, cookies and information you submit. Their own policies apply. Peach upgrades HTTP links to HTTPS. Some sites may be unavailable. Android System WebView and its Safe Browsing provider may perform security checks."
                        )
                        PrivacyPolicySection(
                            heading = "Privacy Shield",
                            body = "Peach filters known ads and trackers on your device. Sign-in redirects use the browser’s normal first-party cookies. Sign-in detection and compatibility exceptions cannot enable third-party cookies. Your shield settings control them. Private mode always blocks third-party cookies. Private browsing does not hide your activity from sites or your network."
                        )
                        if (portalLookupEnabled != null) {
                            PrivacyPolicySection(
                                heading = "Exam portal lookalikes",
                                body = "Peach compares addresses with selected Indian exam portals on your device. By default, if a lookalike address also resembles a sign-in or registration page, Peach asks DuckDuckGo about the exam authority. DuckDuckGo receives a fixed agency name and your IP address. Peach sends no visited address, cookies or form data with this check. A match cannot prove a site is safe. Private tabs skip the lookup. You can turn it off in Settings."
                            )
                        }
                        PrivacyPolicySection(
                            heading = "Clear Session on Exit",
                            body = "This setting is on by default. New history and Peach download records stay in memory for this session. Closing Peach clears tabs and requests removal of cookies, site storage, cache, form data and saved HTTP credentials. Use Clear session and exit in the menu or press Back on the start page. Switching apps keeps the session open. Android may interrupt cleanup, so Peach also clears WebView data before starting a fresh session. Android app backup is disabled."
                        )
                        PrivacyPolicySection(
                            heading = "Private browsing",
                            body = "Changing modes closes tabs, stops playback and clears site data. Private mode always clears on exit and skips new history. Peach requests screen capture protection for the main private window. Bookmarks you save, downloaded files, settings and records saved earlier remain on the device."
                        )
                        PrivacyPolicySection(
                            heading = "Saved records and deletion",
                            body = "With exit clearing off, ordinary browsing can retain site data, up to 500 history entries and up to 30 days of download records. Settings, shortcuts and bookmarks persist until removed. Clear browsing data in Settings removes history, site overrides and download records along with the session. Use Bookmarks to remove bookmarks or Android app storage settings to reset all local preferences."
                        )
                        PrivacyPolicySection(
                            heading = "Downloads and sharing",
                            body = "Android may retain downloaded files, source addresses and notifications even in private mode. Delete files in Downloads or your file manager. Sharing sends the selected page to the app you choose. Peach previews supported shared documents locally with scripting and network access disabled."
                        )
                        PrivacyPolicySection(
                            heading = "Camera and microphone",
                            body = "Secure sites need your approval and Android permission. Approved sites can transmit captured audio or video. SessionPermissionManager holds site grants in memory and clears them on navigation, tab closure or leaving the foreground. On Android 13 and later (API 33+), Peach uses revokeSelfPermissionsOnKill to request revocation when its process ends. Android can retain permissions until then. You can revoke access in Android Settings."
                        )
                        PrivacyPolicySection(
                            heading = "Playback and notifications",
                            body = "Background playback uses a foreground service and may keep the CPU awake. Media controls can show the title and artist outside private mode. Android can show notices for playback, downloads and sensor access. Stop playback in the controls or turn off background playback in Settings."
                        )
                        PrivacyPolicySection(
                            heading = "Privacy questions",
                            body = "Use the Peach Browser project at github.com/mohitantil/Peach_Browser for general questions. Do not post private links, passwords or browsing history publicly."
                        )
                    }
                },
                confirmButton = {
                    TextButton(onClick = { showPrivacyPolicyDialog = false }) {
                        Text(
                            text = "Close",
                            color = PeachColors.Accent,
                            fontFamily = FontFamily.SansSerif,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            )
        }

        if (showAddExceptionDialog) {
            AlertDialog(
                onDismissRequest = { showAddExceptionDialog = false },
                title = {
                    Text("Add Site Exception", fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Bold)
                },
                text = {
                    Column {
                        Text(
                            "Enter a domain (e.g. example.com or news.ycombinator.com) to run in Compatibility Mode.",
                            fontSize = 13.sp,
                            color = Color(0xFF616161),
                            fontFamily = FontFamily.SansSerif
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        OutlinedTextField(
                            value = newExceptionDomain,
                            onValueChange = { newExceptionDomain = it },
                            label = { Text("Domain") },
                            placeholder = { Text("e.g. example.com") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                },
                confirmButton = {
                    Button(
                        onClick = {
                            if (newExceptionDomain.isNotBlank()) {
                                onIntent(BrowserIntent.AddSiteException(newExceptionDomain))
                            }
                            showAddExceptionDialog = false
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF7E57C2))
                    ) {
                        Text("Add Exception", color = Color.White)
                    }
                },
                dismissButton = {
                    TextButton(onClick = { showAddExceptionDialog = false }) {
                        Text("Cancel", color = Color(0xFF757575))
                    }
                }
            )
        }
    }
}

@Composable
fun SettingsToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, fontSize = 15.sp, fontWeight = FontWeight.Medium, color = Color(0xFF1E1E2E), fontFamily = FontFamily.SansSerif)
            Spacer(modifier = Modifier.height(2.dp))
            Text(subtitle, fontSize = 12.sp, color = Color(0xFF757575), fontFamily = FontFamily.SansSerif)
        }
        Spacer(modifier = Modifier.width(12.dp))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color(0xFFF2EDFA),
                checkedTrackColor = Color(0xFF7E57C2)
            )
        )
    }
}

@Composable
private fun PrivacyPolicySection(
    heading: String,
    body: String
) {
    Column {
        Text(
            text = heading,
            fontSize = 13.sp,
            fontWeight = FontWeight.Bold,
            color = PeachColors.Ink,
            fontFamily = FontFamily.SansSerif
        )
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = body,
            fontSize = 12.sp,
            color = PeachColors.Muted,
            fontFamily = FontFamily.SansSerif,
            lineHeight = 17.sp
        )
    }
}

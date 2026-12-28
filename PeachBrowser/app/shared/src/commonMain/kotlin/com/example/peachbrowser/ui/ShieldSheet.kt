package com.example.peachbrowser.ui

import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.peachbrowser.presentation.mvi.BrowserState
import com.example.peachbrowser.presentation.mvi.SiteShieldConfig
import com.example.peachbrowser.ui.theme.PeachColors
import com.example.peachbrowser.util.UrlSanitizer

@Composable
fun ShieldSheet(
    browserState: BrowserState,
    activeUrl: String,
    onDismiss: () -> Unit,
    onToggleShields: (host: String, config: SiteShieldConfig) -> Unit,
    onResetSiteShield: (host: String) -> Unit = {},
    onToggleSiteException: (host: String, addException: Boolean) -> Unit = { _, _ -> },
    onEnableSiteShields: (host: String) -> Unit = { targetHost -> onToggleSiteException(targetHost, false) },
    onShredSiteData: (host: String) -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier
) {
    val host = remember(activeUrl) { UrlSanitizer.extractHost(activeUrl) }
    val matchedOverrideEntry = remember(browserState.siteShieldOverrides, host) {
        if (host.isBlank()) {
            null
        } else {
            browserState.siteShieldOverrides.entries
                .filter { host == it.key || host.endsWith(".${it.key}") }
                .maxByOrNull { it.key.length }
        }
    }
    val matchedOverrideHost = matchedOverrideEntry?.key
    val hasOverride = matchedOverrideEntry != null
    val matchedExceptionDomain = remember(browserState.siteExceptions, host) {
        if (host.isBlank()) {
            null
        } else {
            browserState.siteExceptions
                .filter { host == it || host.endsWith(".$it") }
                .maxByOrNull { it.length }
        }
    }
    val isSiteException = matchedExceptionDomain != null
    val isInheritedException = matchedExceptionDomain != null && matchedExceptionDomain != host
    val blockedCount = remember(browserState.blockedCountsByHost, host) {
        if (host.isBlank()) 0 else (browserState.blockedCountsByHost[host] ?: 0)
    }

    val currentConfig = remember(
        matchedOverrideEntry,
        isSiteException,
        blockedCount,
        browserState.isAdBlockEnabled,
        browserState.isFarblingEnabled,
        browserState.isPrivateMode
    ) {
        matchedOverrideEntry?.value ?: SiteShieldConfig(
            shieldsUp = !isSiteException && browserState.isAdBlockEnabled,
            blockTrackersAndAds = !isSiteException && browserState.isAdBlockEnabled,
            blockScripts = false,
            blockFingerprinting = !isSiteException && browserState.isAdBlockEnabled && browserState.isFarblingEnabled,
            blockCookies = browserState.isAdBlockEnabled || browserState.isPrivateMode,
            blockedCount = blockedCount
        )
    }

    var shieldsUp by remember(currentConfig) { mutableStateOf(currentConfig.shieldsUp) }
    var blockTrackers by remember(currentConfig) { mutableStateOf(currentConfig.blockTrackersAndAds) }
    var blockScripts by remember(currentConfig) { mutableStateOf(currentConfig.blockScripts) }
    var blockFingerprinting by remember(currentConfig) { mutableStateOf(currentConfig.blockFingerprinting) }
    var blockCookies by remember(currentConfig) { mutableStateOf(currentConfig.blockCookies) }
    var showAdvanced by remember { mutableStateOf(false) }

    fun emitUpdate(
        newShieldsUp: Boolean = shieldsUp,
        newBlockTrackers: Boolean = blockTrackers,
        newBlockScripts: Boolean = blockScripts,
        newBlockFingerprinting: Boolean = blockFingerprinting,
        newBlockCookies: Boolean = blockCookies
    ) {
        onToggleShields(
            host,
            currentConfig.copy(
                shieldsUp = newShieldsUp,
                blockTrackersAndAds = newBlockTrackers,
                blockScripts = newBlockScripts,
                blockFingerprinting = newBlockFingerprinting,
                blockCookies = newBlockCookies
            )
        )
    }

    val effectiveUp = shieldsUp && !isSiteException
    val cookiesBlocked = browserState.isPrivateMode ||
        (blockCookies && (if (hasOverride) shieldsUp else browserState.isAdBlockEnabled))

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        color = PeachColors.SurfaceMuted,
        tonalElevation = 16.dp,
        shadowElevation = 24.dp
    ) {
        Column(
            modifier = Modifier
                .padding(horizontal = 24.dp, vertical = 20.dp)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 16.dp),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .size(width = 36.dp, height = 4.dp)
                        .clip(CircleShape)
                        .background(PeachColors.Border)
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 16.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Surface(
                        shape = CircleShape,
                        color = if (effectiveUp) PeachColors.ShieldActiveBg else PeachColors.AccentSoft,
                        modifier = Modifier.size(42.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text(
                                text = if (isSiteException) "⚡" else if (effectiveUp) "🛡️" else "○",
                                fontSize = 20.sp
                            )
                        }
                    }
                    Spacer(Modifier.width(12.dp))
                    Column {
                        Text(
                            text = if (host.isNotBlank()) host else "Active Tab",
                            fontFamily = FontFamily.SansSerif,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.Bold,
                            color = PeachColors.Ink
                        )
                        Text(
                            text = when {
                                isInheritedException -> "Compatibility mode (via $matchedExceptionDomain)"
                                isSiteException -> "Compatibility mode"
                                effectiveUp -> "Shields active"
                                matchedOverrideHost != null && matchedOverrideHost != host -> "Shields paused (via $matchedOverrideHost)"
                                else -> "Shields paused for this site"
                            },
                            fontFamily = FontFamily.SansSerif,
                            fontSize = 13.sp,
                            color = if (effectiveUp) PeachColors.ShieldActive else PeachColors.Accent
                        )
                    }
                }

                Switch(
                    checked = effectiveUp,
                    enabled = host.isNotBlank() && !isInheritedException,
                    onCheckedChange = { checked ->
                        if (isSiteException && checked) {
                            onEnableSiteShields(host)
                        } else if (checked && !shieldsUp) {
                            val allFiltersDisabled = !blockTrackers && !blockScripts && !blockFingerprinting && !blockCookies
                            val nextBlockTrackers = true
                            val nextBlockFingerprinting = if (!hasOverride || allFiltersDisabled) {
                                browserState.isFarblingEnabled
                            } else {
                                blockFingerprinting
                            }
                            val nextBlockCookies = if (!hasOverride || allFiltersDisabled) {
                                true
                            } else {
                                blockCookies
                            }
                            shieldsUp = true
                            blockTrackers = nextBlockTrackers
                            blockFingerprinting = nextBlockFingerprinting
                            blockCookies = nextBlockCookies
                            emitUpdate(
                                newShieldsUp = true,
                                newBlockTrackers = nextBlockTrackers,
                                newBlockFingerprinting = nextBlockFingerprinting,
                                newBlockCookies = nextBlockCookies
                            )
                        } else {
                            shieldsUp = checked
                            emitUpdate(newShieldsUp = checked)
                        }
                    },
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = Color.White,
                        checkedTrackColor = PeachColors.ShieldActive,
                        uncheckedThumbColor = PeachColors.Muted,
                        uncheckedTrackColor = PeachColors.Border
                    )
                )
            }

            // Live telemetry card
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 6.dp),
                shape = RoundedCornerShape(16.dp),
                color = if (effectiveUp) PeachColors.ShieldActiveBg else PeachColors.Surface,
                border = BorderStroke(1.dp, if (effectiveUp) PeachColors.ShieldActiveBorder else PeachColors.Border)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "$blockedCount blocked",
                            fontFamily = FontFamily.SansSerif,
                            fontSize = 20.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (effectiveUp) PeachColors.ShieldActive else PeachColors.Ink
                        )
                        Text(
                            text = when {
                                effectiveUp && blockTrackers && cookiesBlocked -> "Ads, trackers & third-party cookies filtered"
                                effectiveUp && blockTrackers -> "Ads and trackers filtered"
                                cookiesBlocked -> "Third-party cookies blocked"
                                else -> "Ad and cookie filtering is off"
                            },
                            fontFamily = FontFamily.SansSerif,
                            fontSize = 12.sp,
                            color = PeachColors.Muted
                        )
                    }
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = if (effectiveUp) PeachColors.ShieldActive else PeachColors.Accent,
                        modifier = Modifier.padding(start = 12.dp)
                    ) {
                        Text(
                            text = if (effectiveUp) "ON" else "OFF",
                            fontFamily = FontFamily.SansSerif,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color.White,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                        )
                    }
                }
            }

            if (host.isNotBlank()) {
                Spacer(Modifier.height(6.dp))
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .clickable {
                            val targetDomain = matchedExceptionDomain ?: host
                            onToggleSiteException(targetDomain, !isSiteException)
                        },
                    shape = RoundedCornerShape(14.dp),
                    color = if (isSiteException) PeachColors.AccentSoft else PeachColors.Surface,
                    border = BorderStroke(1.dp, PeachColors.Border)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = when {
                                    isInheritedException -> "Compatibility Mode (via $matchedExceptionDomain)"
                                    isSiteException -> "Compatibility Mode enabled"
                                    else -> "Compatibility Mode"
                                },
                                fontFamily = FontFamily.SansSerif,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = PeachColors.Accent
                            )
                            Text(
                                text = when {
                                    isInheritedException -> "Removes exception for $matchedExceptionDomain"
                                    isSiteException -> "Ad and fingerprint filters are off"
                                    else -> "Skip ad and fingerprint filters for this site"
                                },
                                fontFamily = FontFamily.SansSerif,
                                fontSize = 11.sp,
                                color = PeachColors.Muted
                            )
                        }
                        Text(
                            text = if (isSiteException) "REMOVE" else "ALLOW",
                            fontFamily = FontFamily.SansSerif,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = PeachColors.Accent
                        )
                    }
                }
            }

            if (hasOverride && matchedOverrideHost != null) {
                Spacer(Modifier.height(6.dp))
                TextButton(
                    onClick = { onResetSiteShield(matchedOverrideHost) },
                    modifier = Modifier.align(Alignment.End)
                ) {
                    Text(
                        text = if (matchedOverrideHost != host) "Reset override ($matchedOverrideHost)" else "Reset site to defaults",
                        fontFamily = FontFamily.SansSerif,
                        fontSize = 12.sp,
                        color = PeachColors.Accent
                    )
                }
            }

            Spacer(Modifier.height(8.dp))

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .clickable { showAdvanced = !showAdvanced }
                    .padding(vertical = 10.dp, horizontal = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Site controls",
                    fontFamily = FontFamily.SansSerif,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = PeachColors.Ink
                )
                Text(
                    text = if (showAdvanced) "▲" else "▼",
                    fontSize = 12.sp,
                    color = PeachColors.Accent
                )
            }

            AnimatedVisibility(visible = showAdvanced) {
                Column(modifier = Modifier.fillMaxWidth().padding(top = 4.dp)) {
                    ShieldRowItem(
                        icon = "🚫",
                        title = "Block trackers & ads",
                        subtitle = "Network and cosmetic filtering",
                        checked = blockTrackers && effectiveUp,
                        enabled = effectiveUp && host.isNotBlank(),
                        onCheckedChange = { checked ->
                            blockTrackers = checked
                            emitUpdate(newBlockTrackers = checked)
                        }
                    )
                    ShieldRowItem(
                        icon = "🍪",
                        title = "Block third-party cookies",
                        subtitle = if (browserState.isPrivateMode) "Always blocked during private browsing" else "Sign-in pages follow this setting",
                        checked = cookiesBlocked,
                        enabled = !browserState.isPrivateMode && effectiveUp && host.isNotBlank(),
                        onCheckedChange = { checked ->
                            blockCookies = checked
                            emitUpdate(newBlockCookies = checked)
                        }
                    )
                    ShieldRowItem(
                        icon = "🎭",
                        title = "Fingerprint protection",
                        subtitle = "Adds per-session canvas and audio noise",
                        checked = blockFingerprinting && effectiveUp,
                        enabled = effectiveUp && host.isNotBlank(),
                        onCheckedChange = { checked ->
                            blockFingerprinting = checked
                            emitUpdate(newBlockFingerprinting = checked)
                        }
                    )
                    ShieldRowItem(
                        icon = "⚡",
                        title = "Block scripts",
                        subtitle = "Disables JavaScript on this site",
                        checked = blockScripts && effectiveUp,
                        enabled = effectiveUp && host.isNotBlank(),
                        onCheckedChange = { checked ->
                            blockScripts = checked
                            emitUpdate(newBlockScripts = checked)
                        }
                    )

                    val lowerUrl = activeUrl.trim().lowercase()
                    val isHttps = lowerUrl.startsWith("https://")
                    val isLocal = lowerUrl.startsWith("file://") || lowerUrl.startsWith("content://")
                    val isBlankOrAbout = lowerUrl.isBlank() || lowerUrl.startsWith("about:")
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp),
                        shape = RoundedCornerShape(14.dp),
                        color = PeachColors.Surface,
                        border = BorderStroke(1.dp, PeachColors.Border)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    when {
                                        isHttps -> "🔒"
                                        isLocal -> "📄"
                                        isBlankOrAbout -> "ℹ️"
                                        else -> "⚠️"
                                    },
                                    fontSize = 15.sp
                                )
                                Spacer(Modifier.width(12.dp))
                                Column {
                                    Text(
                                        when {
                                            isHttps -> "HTTPS address"
                                            isLocal -> "Local document"
                                            isBlankOrAbout -> "No network connection"
                                            else -> "Connection is not encrypted"
                                        },
                                        fontFamily = FontFamily.SansSerif,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = PeachColors.Ink
                                    )
                                    Text(
                                        when {
                                            isHttps -> "Mixed content blocked on Android"
                                            isLocal -> "Loaded from device storage"
                                            isBlankOrAbout -> "Internal or blank page"
                                            else -> "No HTTPS on current URL"
                                        },
                                        fontFamily = FontFamily.SansSerif,
                                        fontSize = 11.sp,
                                        color = PeachColors.Muted
                                    )
                                }
                            }
                            Text(
                                when {
                                    isHttps -> "HTTPS"
                                    isLocal -> "LOCAL"
                                    isBlankOrAbout -> "—"
                                    else -> "HTTP"
                                },
                                fontFamily = FontFamily.SansSerif,
                                fontSize = 12.sp,
                                color = when {
                                    isHttps -> PeachColors.Safe
                                    isLocal || isBlankOrAbout -> PeachColors.Muted
                                    else -> PeachColors.Danger
                                },
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }

                    if (host.isNotBlank()) {
                        Spacer(Modifier.height(6.dp))
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .clickable {
                                    onShredSiteData(host)
                                    onDismiss()
                                },
                            shape = RoundedCornerShape(14.dp),
                            color = PeachColors.DangerBg,
                            border = BorderStroke(1.dp, PeachColors.DangerBorder)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 13.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center
                            ) {
                                Text("Clear cookies & data for this site",
                                    fontFamily = FontFamily.SansSerif,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = PeachColors.Danger
                                )
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(12.dp))

            Text(
                text = "Changes reload the current tab. Site overrides persist until reset or cleared.",
                fontFamily = FontFamily.SansSerif,
                fontSize = 11.sp,
                color = PeachColors.Muted,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth()
            )

            Spacer(Modifier.height(14.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(onClick = onOpenSettings) {
                    Text(
                        "All settings",
                        fontFamily = FontFamily.SansSerif,
                        fontSize = 13.sp,
                        color = PeachColors.Accent
                    )
                }

                Button(
                    onClick = onDismiss,
                    colors = ButtonDefaults.buttonColors(containerColor = PeachColors.Accent),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text(
                        "Done",
                        fontFamily = FontFamily.SansSerif,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color.White
                    )
                }
            }
        }
    }
}

@Composable
private fun ShieldRowItem(
    icon: String,
    title: String,
    subtitle: String,
    checked: Boolean,
    enabled: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        shape = RoundedCornerShape(14.dp),
        color = PeachColors.Surface,
        border = BorderStroke(1.dp, PeachColors.Border)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f)
            ) {
                Text(icon, fontSize = 16.sp)
                Spacer(Modifier.width(12.dp))
                Column {
                    Text(
                        text = title,
                        fontFamily = FontFamily.SansSerif,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        color = if (enabled) PeachColors.Ink else PeachColors.Muted
                    )
                    Text(
                        text = subtitle,
                        fontFamily = FontFamily.SansSerif,
                        fontSize = 11.sp,
                        color = PeachColors.Muted
                    )
                }
            }
            Switch(
                checked = checked,
                onCheckedChange = onCheckedChange,
                enabled = enabled,
                colors = SwitchDefaults.colors(
                    checkedThumbColor = Color.White,
                    checkedTrackColor = PeachColors.Accent,
                    uncheckedThumbColor = PeachColors.Muted,
                    uncheckedTrackColor = PeachColors.Border
                )
            )
        }
    }
}

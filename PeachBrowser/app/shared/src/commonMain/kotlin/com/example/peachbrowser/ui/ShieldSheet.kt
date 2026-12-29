package com.example.peachbrowser.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.peachbrowser.presentation.mvi.BrowserState
import com.example.peachbrowser.presentation.mvi.LoginLifetime
import com.example.peachbrowser.presentation.mvi.SiteShieldConfig
import com.example.peachbrowser.ui.theme.PeachColors
import com.example.peachbrowser.util.UrlSanitizer
import com.example.peachbrowser.util.supportsLoginProfiles

@Composable
internal fun SiteShieldButton(state: BrowserState, host: String, exception: Boolean, onClick: () -> Unit) {
    val enabled = !exception && (state.shieldOverrideFor(host)?.value?.shieldsUp ?: state.isAdBlockEnabled)
    val tint = if (enabled) PeachColors.ShieldActive else PeachColors.Muted
    IconButton(onClick, Modifier.size(48.dp).semantics {
        contentDescription = "Site privacy"
        stateDescription = when {
            exception -> "Compatibility mode"
            enabled -> "Shields on"
            else -> "Shields off"
        }
    }) {
        Canvas(Modifier.size(26.dp)) {
            val u = size.width / 24
            val shield = Path().apply {
                moveTo(12*u, 2*u)
                lineTo(21*u, 5*u)
                cubicTo(21*u, 14*u, 20*u, 18*u, 12*u, 22*u)
                cubicTo(4*u, 18*u, 3*u, 14*u, 3*u, 5*u)
                close()
            }
            drawPath(shield, tint.copy(alpha = 0.12f))
            drawPath(shield, tint, style = Stroke(1.8f*u))
            val mark = Path().apply {
                if (enabled) {
                    moveTo(8*u, 11*u)
                    lineTo(11*u, 14*u)
                    lineTo(16*u, 9*u)
                } else {
                    moveTo(8*u, 12*u)
                    lineTo(16*u, 12*u)
                }
            }
            drawPath(mark, tint, style = Stroke(2*u))
        }
    }
}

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
    modifier: Modifier = Modifier,
    onLoginLifetime: (String, LoginLifetime?) -> Unit = { _, _ -> }
) {
    val host = UrlSanitizer.extractHost(activeUrl)
    val rawHost = UrlSanitizer.extractRawHost(activeUrl)
    val exception = browserState.siteExceptions.filter { host == it || host.endsWith(".$it") }.maxByOrNull { it.length }
    val override = browserState.shieldOverrideFor(host)
    val config = override?.value ?: SiteShieldConfig(
        shieldsUp = browserState.isAdBlockEnabled,
        blockFingerprinting = browserState.isFarblingEnabled
    )
    val enabled = exception == null && config.shieldsUp
    val secure = activeUrl.startsWith("https://", true)
    val privateMode = browserState.isPrivateMode
    Surface(modifier.fillMaxWidth(), shape = RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp),
        color = PeachColors.Surface) {
        Column(Modifier.navigationBarsPadding().padding(20.dp, 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Site privacy", Modifier.weight(1f), fontSize = 22.sp, fontWeight = FontWeight.Bold)
                TextButton(onClick = onDismiss) { Text("Done") }
            }
            if (host.isBlank()) {
                Text("Site controls are available on web pages.")
                return@Column
            }
            Text(rawHost, fontWeight = FontWeight.SemiBold)
            val connection = if (secure) "HTTPS" else "Insecure connection"
            Text("$connection  ·  ${browserState.blockedCountsByHost[host] ?: 0} blocked" +
                if (privateMode) "  ·  Private" else "", color = PeachColors.Muted, fontSize = 13.sp)
            Column(Modifier.verticalScroll(rememberScrollState())) {
                PrivacySwitch("Site shields", enabled) {
                    if (it && exception != null && exception != host) onToggleSiteException(exception, false)
                    if (it) onEnableSiteShields(host) else onToggleShields(host, config.copy(shieldsUp = false))
                }
                if (exception != null) Text("Compatibility mode for $exception", color = PeachColors.Muted)
                PrivacySwitch("Block advertisements", enabled && config.blockAds, enabled) {
                    onToggleShields(host, config.copy(blockAds = it))
                }
                PrivacySwitch("Block trackers", enabled && config.blockTrackers, enabled) {
                    onToggleShields(host, config.copy(blockTrackers = it))
                }
                PrivacySwitch("Third-party cookies", !privateMode && (override?.value?.let { !it.shieldsUp || !it.blockCookies } ?: !browserState.isAdBlockEnabled),
                    enabled && !privateMode) { onToggleShields(host, config.copy(blockCookies = !it)) }
                PrivacySwitch("Fingerprint protection", enabled && config.blockFingerprinting, enabled) {
                    onToggleShields(host, config.copy(blockFingerprinting = it))
                }
                PrivacySwitch("Block scripts", enabled && config.blockScripts, enabled) {
                    onToggleShields(host, config.copy(blockScripts = it))
                }
                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                Text("Remember login", fontWeight = FontWeight.Bold, fontSize = 17.sp)
                when {
                    privateMode -> Text("Private tabs never use saved logins.")
                    !secure -> Text("Login choices require HTTPS.")
                    !supportsLoginProfiles() -> Text("This WebView cannot isolate logins. Browser defaults apply.")
                    else -> {
                        val selected = browserState.loginLifetimes[rawHost]
                        val defaultLabel = if (browserState.isClearSessionOnExitEnabled)
                            "Browser default (clear on exit)" else "Browser default (keep site data)"
                        Text("Changing this choice starts a fresh session for this host. Sites can still expire logins.",
                            fontSize = 13.sp, color = PeachColors.Muted)
                        Column(Modifier.selectableGroup()) {
                            (listOf(null) + LoginLifetime.entries).forEach { option ->
                                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(
                                    selected = selected == option, role = Role.RadioButton,
                                    onClick = { if (selected != option) onLoginLifetime(rawHost, option) }
                                ), verticalAlignment = Alignment.CenterVertically) {
                                    RadioButton(selected == option, onClick = null)
                                    Spacer(Modifier.width(12.dp))
                                    Text(option?.label ?: defaultLabel)
                                }
                            }
                        }
                    }
                }
                OutlinedButton(onClick = { onShredSiteData(rawHost); onDismiss() },
                    modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)) { Text("Clear this site’s data") }
                if (override != null) TextButton(onClick = { onResetSiteShield(override.key) }) {
                    Text("Reset shields for ${override.key}")
                }
                TextButton(onClick = { onToggleSiteException(exception ?: host, exception == null) }) {
                    Text(if (exception != null) "Remove exception for $exception" else "Add site exception")
                }
                TextButton(onClick = onOpenSettings) { Text("Privacy settings") }
            }
        }
    }
}

@Composable
private fun PrivacySwitch(label: String, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(checked, enabled, Role.Switch, onValueChange = onChange),
        verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), color = if (enabled) PeachColors.Ink else PeachColors.Muted)
        Switch(checked, onCheckedChange = null, enabled = enabled)
    }
}

package com.lootly.app.ui.dashboard

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.lootly.app.BuildConfig
import com.lootly.app.ui.components.ActiveBadgeCard
import com.lootly.app.ui.components.AutoPauseCard
import com.lootly.app.ui.components.BadgesDropsCard
import com.lootly.app.ui.components.LiveMinerConsoleCard
import com.lootly.app.ui.components.PermissionHealthBar
import com.lootly.app.ui.theme.MinerColors
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

@Composable
fun DashboardScreen(
    uiState: DashboardUiState,
    onLoginClick: () -> Unit,
    onLogoutClick: () -> Unit,
    onSwitchAccountClick: () -> Unit,
    onMasterToggle: (Boolean) -> Unit,
    onTogglePause: () -> Unit,
    onForceRefreshBadges: () -> Unit,
    onPinBadge: (String?) -> Unit,
    onBadgesToggle: (Boolean) -> Unit,
    onDropsToggle: (Boolean) -> Unit,
    onAutoPauseToggle: (Boolean) -> Unit,
    onOpenUsageSettings: () -> Unit,
    onRequestBatteryExemption: () -> Unit,
    onRequestNotifications: () -> Unit,
    onDismissUsageOnboarding: () -> Unit,
    onClearLogs: () -> Unit
) {
    val haptics = LocalHapticFeedback.current
    val context = LocalContext.current
    var showLogoutDialog by remember { mutableStateOf(false) }
    var showEligible by remember { mutableStateOf(false) }
    var latestRelease by remember { mutableStateOf<Pair<String, String>?>(null) }
    var updateProgress by remember { mutableStateOf<Int?>(null) }
    val scope = rememberCoroutineScope()
    val session = uiState.session

    LaunchedEffect(Unit) {
        latestRelease = withContext(Dispatchers.IO) {
            runCatching {
                val conn = (URL("https://api.github.com/repos/meowoccino/Lootly/releases/latest").openConnection() as HttpURLConnection).apply {
                    connectTimeout = 5000
                    readTimeout = 5000
                    setRequestProperty("Accept", "application/vnd.github+json")
                    setRequestProperty("User-Agent", "Lootly-Android")
                }
                if (conn.responseCode == 200) {
                    val json = JSONObject(conn.inputStream.bufferedReader().readText())
                    val tag = json.optString("tag_name").trim().removePrefix("v")
                    val assets = json.optJSONArray("assets")
                    var apkUrl: String? = null
                    if (assets != null) {
                        for (i in 0 until assets.length()) {
                            val asset = assets.optJSONObject(i) ?: continue
                            val name = asset.optString("name")
                            val dl = asset.optString("browser_download_url")
                            if (name.endsWith(".apk", ignoreCase = true) && dl.startsWith("https://github.com/meowoccino/Lootly/")) {
                                apkUrl = dl
                                break
                            }
                        }
                    }
                    val fallbackUrl = json.optString("html_url").ifBlank { "https://github.com/meowoccino/Lootly/releases/latest" }
                    val cur = BuildConfig.VERSION_NAME.trim().removePrefix("v")
                    if (tag.isNotBlank() && isNewerVersion(tag, cur)) tag to (apkUrl ?: fallbackUrl) else null
                } else null
            }.getOrNull()
        }
    }

    BackHandler(enabled = showEligible) {
        showEligible = false
    }

    Scaffold(
        containerColor = MinerColors.Ground
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 8.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Top Bar #4: Circular avatar + username on left; Master Switch on right
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier
                        .clip(CircleShape)
                        .clickable {
                            if (session != null) {
                                showLogoutDialog = true
                            } else {
                                onLoginClick()
                            }
                        }
                        .padding(end = 8.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(MinerColors.PanelRaised)
                            .border(
                                width = 2.dp,
                                color = if (session != null) MinerColors.TwitchViolet else MinerColors.HairlineBright,
                                shape = CircleShape
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        val avatarUrl = session?.avatarUrl
                        if (!avatarUrl.isNullOrBlank()) {
                            AsyncImage(
                                model = avatarUrl,
                                contentDescription = session.effectiveDisplayName,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(CircleShape)
                            )
                        } else if (session != null) {
                            Text(
                                text = session.effectiveDisplayName.take(1).uppercase(Locale.ROOT),
                                color = MinerColors.TextPrimary,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.Person,
                                contentDescription = "Sign In",
                                modifier = Modifier.size(18.dp),
                                tint = MinerColors.TextSecondary
                            )
                        }
                    }

                    Text(
                        text = session?.effectiveDisplayName ?: "Sign In",
                        color = MinerColors.TextPrimary,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = (-0.2).sp
                    )
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    latestRelease?.let { (_, downloadUrl) ->
                        val pct = updateProgress
                        if (pct != null) {
                            Text(
                                text = "$pct%",
                                color = Color(0xFFC4A1FF),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.CloudDownload,
                                contentDescription = "Install update",
                                modifier = Modifier
                                    .size(22.dp)
                                    .clickable {
                                        if (!downloadUrl.endsWith(".apk", ignoreCase = true)) {
                                            runCatching {
                                                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(downloadUrl)))
                                            }
                                            return@clickable
                                        }
                                        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O &&
                                            !context.packageManager.canRequestPackageInstalls()
                                        ) {
                                            runCatching {
                                                context.startActivity(
                                                    Intent(
                                                        android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                                        Uri.parse("package:${context.packageName}")
                                                    )
                                                )
                                            }
                                            return@clickable
                                        }
                                        scope.launch {
                                            updateProgress = 0
                                            val apkFile = withContext(Dispatchers.IO) {
                                                runCatching {
                                                    val dir = java.io.File(context.cacheDir, "updates").apply { mkdirs() }
                                                    val out = java.io.File(dir, "Lootly.apk")
                                                    val conn = (URL(downloadUrl).openConnection() as HttpURLConnection).apply {
                                                        instanceFollowRedirects = true
                                                        connectTimeout = 10_000
                                                        readTimeout = 30_000
                                                        setRequestProperty("User-Agent", "Lootly-Android")
                                                    }
                                                    val total = conn.contentLengthLong
                                                    conn.inputStream.use { input ->
                                                        out.outputStream().use { output ->
                                                            val buf = ByteArray(16 * 1024)
                                                            var read = 0L
                                                            while (true) {
                                                                val n = input.read(buf)
                                                                if (n <= 0) break
                                                                output.write(buf, 0, n)
                                                                read += n
                                                                if (total > 0) {
                                                                    val p = ((read * 100) / total).toInt().coerceIn(0, 100)
                                                                    withContext(Dispatchers.Main) { updateProgress = p }
                                                                }
                                                            }
                                                        }
                                                    }
                                                    out
                                                }.getOrNull()
                                            }
                                            updateProgress = null
                                            if (apkFile != null && apkFile.exists()) {
                                                runCatching {
                                                    val uri = androidx.core.content.FileProvider.getUriForFile(
                                                        context,
                                                        "${context.packageName}.fileprovider",
                                                        apkFile
                                                    )
                                                    val installIntent = Intent(Intent.ACTION_VIEW).apply {
                                                        setDataAndType(uri, "application/vnd.android.package-archive")
                                                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                                                    }
                                                    context.startActivity(installIntent)
                                                }
                                            }
                                        }
                                    },
                                tint = Color(0xFFC4A1FF)
                            )
                        }
                    }

                    Switch(
                        checked = uiState.minerStatus.runState.isServiceActive,
                        onCheckedChange = { enabled ->
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            if (session == null && enabled) {
                                onLoginClick()
                            } else {
                                onMasterToggle(enabled)
                            }
                        },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = MinerColors.Ground,
                            checkedTrackColor = MinerColors.TwitchViolet,
                            uncheckedThumbColor = MinerColors.TextSecondary,
                            uncheckedTrackColor = MinerColors.Hairline,
                            uncheckedBorderColor = MinerColors.Hairline
                        )
                    )
                }
            }

            if (!uiState.permissionHealth.allHealthy) {
                PermissionHealthBar(
                    health = uiState.permissionHealth,
                    onRequestUsageAccess = onOpenUsageSettings,
                    onRequestBatteryUnrestricted = onRequestBatteryExemption,
                    onRequestNotifications = onRequestNotifications
                )
            }

            ActiveBadgeCard(
                snapshot = uiState.minerStatus,
                onForceRefreshBadges = onForceRefreshBadges,
                onTogglePause = onTogglePause,
                onPinBadge = onPinBadge,
                eligibleExpanded = showEligible,
                onToggleEligible = { showEligible = !showEligible },
                badgesEnabled = uiState.badgesEnabled,
                dropsEnabled = uiState.dropsEnabled
            )

            BadgesDropsCard(
                badgesEnabled = uiState.badgesEnabled,
                dropsEnabled = uiState.dropsEnabled,
                autoPauseEnabled = uiState.autoPauseEnabled,
                onBadgesToggle = onBadgesToggle,
                onDropsToggle = onDropsToggle,
                onAutoPauseToggle = onAutoPauseToggle
            )

            LiveMinerConsoleCard(
                logs = uiState.logs,
                onClearLogs = onClearLogs,
                modifier = Modifier.weight(1f)
            )
        }
    }

    if (showLogoutDialog) {
        AlertDialog(
            onDismissRequest = { showLogoutDialog = false },
            containerColor = MinerColors.PanelRaised,
            titleContentColor = MinerColors.TextPrimary,
            textContentColor = MinerColors.TextSecondary,
            title = { Text("Log Out or Re-authenticate") },
            text = {
                Text("This stops the background miner and cleanly clears all WebView cookies and EncryptedSharedPreferences tokens.")
            },
            confirmButton = {
                Button(
                    onClick = {
                        showLogoutDialog = false
                        onSwitchAccountClick()
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MinerColors.TwitchViolet,
                        contentColor = MinerColors.TextPrimary
                    )
                ) {
                    Text("Re-authenticate")
                }
            },
            dismissButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = { showLogoutDialog = false }) {
                        Text("Cancel", color = MinerColors.TextSecondary)
                    }
                    TextButton(
                        onClick = {
                            showLogoutDialog = false
                            onLogoutClick()
                        }
                    ) {
                        Text("Log Out", color = MinerColors.DangerRed)
                    }
                }
            }
        )
    }
}

private fun isNewerVersion(remote: String, local: String): Boolean {
    val r = remote.split(".").map { it.toIntOrNull() ?: 0 }
    val l = local.split(".").map { it.toIntOrNull() ?: 0 }
    val n = maxOf(r.size, l.size)
    for (i in 0 until n) {
        val rv = r.getOrElse(i) { 0 }
        val lv = l.getOrElse(i) { 0 }
        if (rv != lv) return rv > lv
    }
    return false
}

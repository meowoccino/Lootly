package com.lootly.app.ui.components

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.FormatListBulleted
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material.icons.rounded.WorkspacePremium
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.lootly.app.data.model.EligibleBadgeItem
import com.lootly.app.data.model.MinerRunState
import com.lootly.app.data.model.MinerStatusSnapshot
import com.lootly.app.ui.login.LinkAccountActivity
import com.lootly.app.ui.theme.MinerColors
import kotlin.math.PI
import kotlin.math.sin
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ActiveBadgeCard(
    snapshot: MinerStatusSnapshot,
    onForceRefreshBadges: () -> Unit,
    onTogglePause: () -> Unit,
    onPinBadge: (String?) -> Unit = {},
    eligibleExpanded: Boolean = false,
    onToggleEligible: () -> Unit = {},
    badgesEnabled: Boolean = true,
    dropsEnabled: Boolean = true,
    modifier: Modifier = Modifier
) {
    val active = snapshot.activeCampaign
    val pinned = snapshot.pinnedCampaign
    val isPaused = snapshot.runState.isPaused || !snapshot.runState.isServiceActive

    val context = LocalContext.current
    val uiPrefs = remember(context) {
        context.getSharedPreferences("lootly_ui_prefs", android.content.Context.MODE_PRIVATE)
    }
    val hiddenKeysState = remember {
        mutableStateOf(uiPrefs.getStringSet("hidden_drop_keys", emptySet())?.toSet() ?: emptySet())
    }
    val writeHiddenToGo: (Set<String>) -> Unit = remember(context) {
        { keys ->
            runCatching {
                val arr = org.json.JSONArray()
                keys.forEach { k ->
                    val clean = k.trim()
                    if (clean.isNotEmpty()) arr.put(clean)
                }
                java.io.File(context.filesDir, "hidden_campaigns.json").writeText(arr.toString())
            }
        }
    }
    LaunchedEffect(Unit) {
        writeHiddenToGo(hiddenKeysState.value)
    }
    val hiddenKeys = hiddenKeysState.value
    val toggleHiddenKey: (String) -> Unit = remember(uiPrefs, writeHiddenToGo) {
        { key ->
            val current = hiddenKeysState.value
            val updated = if (key in current) current - key else current + key
            hiddenKeysState.value = updated
            uiPrefs.edit().putStringSet("hidden_drop_keys", updated).apply()
            writeHiddenToGo(updated)
        }
    }
    val linkAccountLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        onForceRefreshBadges()
    }
    val refreshRotation = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()

    val sortedEligible = remember(snapshot.eligibleBadges, snapshot.activeCampaign, pinned, badgesEnabled, dropsEnabled, hiddenKeys) {
        val raw = snapshot.eligibleBadges.toMutableList()
        val c = snapshot.activeCampaign
        if (c != null && raw.none { it.badgeName.equals(c.badgeName, ignoreCase = true) || it.campaignName.equals(c.campaignName, ignoreCase = true) }) {
            raw.add(
                0,
                EligibleBadgeItem(
                    campaignName = c.campaignName,
                    badgeName = c.badgeName,
                    allTiers = c.badgeName,
                    gameName = c.category,
                    badgeImageUrl = c.badgeImageUrl,
                    requiredMinutes = c.requiredMinutes.takeIf { it > 0 } ?: 30
                )
            )
        }
        val base = raw.filter { item ->
            if (item.isDrop) dropsEnabled else badgesEnabled
        }
        val originalOrder = base.withIndex().associate { (idx, item) ->
            "${item.campaignName}::${item.badgeName}" to idx
        }
        val linkedBase = base.filter { it.isLinked && "${it.campaignName}::${it.badgeName}" !in hiddenKeys }
        val pinnedTopKey = if (!pinned.isNullOrBlank()) {
            val matched = linkedBase.firstOrNull { it.badgeName.equals(pinned, ignoreCase = true) }
                ?: linkedBase.firstOrNull { it.campaignName.equals(pinned, ignoreCase = true) }
            matched?.let { "${it.campaignName}::${it.badgeName}" }
        } else null
        val activeTopKey = if (c != null) {
            val matched = linkedBase.firstOrNull { it.badgeName.equals(c.badgeName, ignoreCase = true) }
                ?: linkedBase.firstOrNull { it.campaignName.equals(c.campaignName, ignoreCase = true) }
            matched?.let { "${it.campaignName}::${it.badgeName}" }
        } else null

        base.sortedWith(Comparator { a, b ->
            val keyA = "${a.campaignName}::${a.badgeName}"
            val keyB = "${b.campaignName}::${b.badgeName}"
            val hidA = keyA in hiddenKeys
            val hidB = keyB in hiddenKeys
            if (hidA != hidB) return@Comparator hidA.compareTo(hidB)

            val pinA = pinnedTopKey != null && keyA == pinnedTopKey
            val pinB = pinnedTopKey != null && keyB == pinnedTopKey
            if (pinA != pinB) return@Comparator pinB.compareTo(pinA)

            val actA = activeTopKey != null && keyA == activeTopKey
            val actB = activeTopKey != null && keyB == activeTopKey
            if (actA != actB) return@Comparator actB.compareTo(actA)

            if (a.isLinked != b.isLinked) return@Comparator b.isLinked.compareTo(a.isLinked)
            if (a.isDrop != b.isDrop) return@Comparator a.isDrop.compareTo(b.isDrop)

            val endA = a.endsAtIso.ifBlank { "9999-12-31T23:59:59Z" }
            val endB = b.endsAtIso.ifBlank { "9999-12-31T23:59:59Z" }
            val endCmp = endA.compareTo(endB)
            if (endCmp != 0) return@Comparator endCmp

            if (!a.campaignName.equals(b.campaignName, ignoreCase = true)) {
                val reqCmp = a.requiredMinutes.compareTo(b.requiredMinutes)
                if (reqCmp != 0) return@Comparator reqCmp
            }
            (originalOrder[keyA] ?: 0).compareTo(originalOrder[keyB] ?: 0)
        })
    }

    val targetFraction = if (active != null) {
        (active.computedPercent / 100f).coerceIn(0f, 1f)
    } else {
        0f
    }
    val fillFraction by animateFloatAsState(
        targetValue = targetFraction,
        animationSpec = tween(durationMillis = 500),
        label = "liquidFill"
    )

    // Keep the wave phase as State and only read it inside the Canvas draw lambda,
    // so the animation redraws the icon only instead of recomposing the whole card.
    val waveShouldRun = !isPaused && fillFraction > 0.01f
    val waveInfinite = rememberInfiniteTransition(label = "liquidWave")
    val wavePhaseState = waveInfinite.animateFloat(
        initialValue = 0f,
        targetValue = (2.0 * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2600, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "wavePhase"
    )

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(28.dp),
        color = MinerColors.Panel,
        border = BorderStroke(1.dp, MinerColors.Hairline)
    ) {
        Column(
            modifier = Modifier.padding(20.dp)
        ) {
            // Badge icon with Liquid Wave Fill + Title + Auto/Pinned pill + Subtitle
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(58.dp)
                        .clip(RoundedCornerShape(18.dp))
                        .background(MinerColors.PanelRaised),
                    contentAlignment = Alignment.Center
                ) {
                    if (fillFraction > 0.01f) {
                        val waveColor = MinerColors.TwitchViolet.copy(alpha = 0.48f)
                        Canvas(modifier = Modifier.fillMaxSize()) {
                            val w = size.width
                            val h = size.height
                            val wavePhase = if (waveShouldRun) wavePhaseState.value else 0f
                            val baseY = h * (1f - fillFraction)
                            val amp = if (fillFraction >= 0.98f) 0f else 3.5.dp.toPx()
                            val path = Path().apply {
                                moveTo(0f, baseY)
                                val steps = 24
                                for (i in 0..steps) {
                                    val x = w * i / steps
                                    val angle = (i.toFloat() / steps) * (2.0 * PI).toFloat() + wavePhase
                                    val y = baseY + sin(angle) * amp
                                    lineTo(x, y)
                                }
                                lineTo(w, h)
                                lineTo(0f, h)
                                close()
                            }
                            drawPath(path = path, color = waveColor)
                        }
                    }

                    // Prefer the artwork of the exact active tier (campaign-level artwork can be
                    // a different tier's icon for multi-tier campaigns).
                    val heroImageUrl = active?.let { c ->
                        snapshot.eligibleBadges.firstOrNull { item ->
                            item.badgeName.equals(c.badgeName, ignoreCase = true)
                        }?.badgeImageUrl?.takeIf { it.isNotBlank() }
                    } ?: active?.badgeImageUrl?.takeIf { it.isNotBlank() }
                        ?: active?.let { c ->
                            snapshot.eligibleBadges.firstOrNull { item ->
                                item.campaignName.equals(c.campaignName, ignoreCase = true)
                            }?.badgeImageUrl?.takeIf { it.isNotBlank() }
                        }

                    if (!heroImageUrl.isNullOrBlank()) {
                        AsyncImage(
                            model = heroImageUrl,
                            contentDescription = active?.badgeName,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .size(40.dp)
                                .clip(RoundedCornerShape(10.dp))
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.WorkspacePremium,
                            contentDescription = null,
                            modifier = Modifier.size(28.dp),
                            tint = MinerColors.TwitchVioletGlow
                        )
                    }
                }

                Column(modifier = Modifier.weight(1f)) {
                    val title = active?.badgeName ?: when {
                        snapshot.runState == MinerRunState.PAUSED_TWITCH_OPEN -> "Paused · Twitch"
                        snapshot.runState.isPaused -> "Paused · Manual"
                        snapshot.runState == MinerRunState.STANDBY_NO_BADGES -> "Standby · Hourly"
                        snapshot.runState == MinerRunState.STOPPED -> "Stopped · Off"
                        else -> "Scanning · Queue"
                    }
                    Text(
                        text = title,
                        color = MinerColors.TextPrimary,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.height(3.dp))
                    val subtitle = if (active != null) {
                        buildString {
                            if (active.channelLogin.isNotBlank()) append(active.channelLogin)
                            if (active.category.isNotBlank()) {
                                if (isNotEmpty()) append(" · ")
                                append(active.category)
                            }
                        }.ifBlank { active.campaignName }
                    } else {
                        when {
                            snapshot.runState == MinerRunState.PAUSED_TWITCH_OPEN -> "Resumes when closed"
                            snapshot.runState.isPaused -> "Tap play to resume"
                            snapshot.runState == MinerRunState.STANDBY_NO_BADGES -> "No eligible items"
                            snapshot.runState == MinerRunState.STOPPED -> "Switch on above"
                            else -> "Badges & drops"
                        }
                    }
                    Text(
                        text = subtitle,
                        color = MinerColors.TextSecondary,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            // Clean bare icon action bar
            HorizontalDivider(
                modifier = Modifier.padding(vertical = 16.dp),
                thickness = 0.5.dp,
                color = Color(0xFF222534)
            )

            val isManual = !pinned.isNullOrBlank()
            val activeTint = Color(0xFFC4A1FF)
            val idleTint = Color(0xFF8B90A5)

            val eligibleTint by animateColorAsState(
                targetValue = if (eligibleExpanded) activeTint else idleTint,
                label = "eligibleTint"
            )
            val pauseTint by animateColorAsState(
                targetValue = if (snapshot.runState.isPaused) activeTint else idleTint,
                label = "pauseTint"
            )
            val refreshTint by animateColorAsState(
                targetValue = if (refreshRotation.isRunning) activeTint else idleTint,
                label = "refreshTint"
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceAround,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .clickable(enabled = sortedEligible.isNotEmpty(), onClick = onToggleEligible),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.FormatListBulleted,
                        contentDescription = "Eligible",
                        modifier = Modifier.size(21.dp),
                        tint = eligibleTint
                    )
                }

                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .clickable(enabled = isManual) { onPinBadge(null) },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (isManual) Icons.Rounded.PushPin else Icons.Rounded.AutoAwesome,
                        contentDescription = if (isManual) "Manual Mode" else "Auto Mode",
                        modifier = Modifier.size(20.dp),
                        tint = activeTint
                    )
                }

                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .clickable(enabled = snapshot.runState.isServiceActive, onClick = onTogglePause),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (snapshot.runState.isPaused) Icons.Rounded.PlayArrow else Icons.Rounded.Pause,
                        contentDescription = if (snapshot.runState.isPaused) "Resume" else "Pause",
                        modifier = Modifier.size(22.dp),
                        tint = pauseTint
                    )
                }

                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .clickable {
                            onForceRefreshBadges()
                            scope.launch {
                                refreshRotation.snapTo(0f)
                                refreshRotation.animateTo(
                                    targetValue = 360f,
                                    animationSpec = tween(durationMillis = 650, easing = FastOutSlowInEasing)
                                )
                            }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = "Refresh",
                        modifier = Modifier
                            .size(21.dp)
                            .rotate(refreshRotation.value),
                        tint = refreshTint
                    )
                }
            }

            val activeRowKey = remember(sortedEligible, active, hiddenKeys) {
                if (active == null) return@remember null
                val linked = sortedEligible.filter { it.isLinked && "${it.campaignName}::${it.badgeName}" !in hiddenKeys }
                val matched = linked.firstOrNull { it.badgeName.equals(active.badgeName, ignoreCase = true) }
                    ?: linked.firstOrNull { it.campaignName.equals(active.campaignName, ignoreCase = true) }
                matched?.let { "${it.campaignName}::${it.badgeName}" }
            }
            val pinnedRowKey = remember(sortedEligible, pinned, hiddenKeys) {
                if (pinned.isNullOrBlank()) return@remember null
                val linked = sortedEligible.filter { it.isLinked && "${it.campaignName}::${it.badgeName}" !in hiddenKeys }
                val matched = linked.firstOrNull { it.badgeName.equals(pinned, ignoreCase = true) }
                    ?: linked.firstOrNull { it.campaignName.equals(pinned, ignoreCase = true) }
                matched?.let { "${it.campaignName}::${it.badgeName}" }
            }
            val highlightedKey = activeRowKey ?: pinnedRowKey

            val maxListHeight = minOf(sortedEligible.size * 58, 220).dp
            val wantOpen = eligibleExpanded && sortedEligible.isNotEmpty()
            // Progress is read only in the layout/draw phases (never in composition),
            // so expanding/collapsing doesn't recompose the card on every frame.
            val reveal = remember { Animatable(0f) }
            var listComposed by remember { mutableStateOf(false) }
            LaunchedEffect(wantOpen) {
                if (wantOpen) {
                    listComposed = true
                    reveal.animateTo(1f, tween(durationMillis = 180, easing = FastOutSlowInEasing))
                } else {
                    reveal.animateTo(0f, tween(durationMillis = 150, easing = FastOutSlowInEasing))
                    listComposed = false
                }
            }
            val eligibleListState = androidx.compose.foundation.lazy.rememberLazyListState()

            if (sortedEligible.isNotEmpty() && listComposed) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .layout { measurable, constraints ->
                            val placeable = measurable.measure(
                                constraints.copy(minHeight = 0, maxHeight = androidx.compose.ui.unit.Constraints.Infinity)
                            )
                            val h = (placeable.height * reveal.value).toInt()
                            layout(placeable.width, h) { placeable.place(0, 0) }
                        }
                        .clipToBounds()
                        .graphicsLayer { alpha = reveal.value }
                ) {
                    LazyColumn(
                        state = eligibleListState,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(maxListHeight + 16.dp)
                            .padding(top = 16.dp)
                    ) {
                        itemsIndexed(
                            items = sortedEligible,
                            key = { _, item -> "${item.campaignName}::${item.badgeName}" },
                            contentType = { _, _ -> "eligible_row" }
                        ) { index, item ->
                            val itemKey = "${item.campaignName}::${item.badgeName}"
                            val isHidden = itemKey in hiddenKeys
                            val isActiveRow = itemKey == activeRowKey && !isHidden
                            val isPinned = itemKey == pinnedRowKey && !isHidden
                            val isHighlighted = itemKey == highlightedKey && !isHidden
                            val isUnlinked = item.isDrop && !item.isLinked && !isHighlighted
                            val isExpiringSoon = remember(item.endsAtIso) {
                                isEndingWithin24Hours(item.endsAtIso)
                            }
                            val amber = Color(0xFFF5A623)

                            val currentIsHidden by androidx.compose.runtime.rememberUpdatedState(isHidden)
                            val currentItemKey by androidx.compose.runtime.rememberUpdatedState(itemKey)
                            val currentIsPinned by androidx.compose.runtime.rememberUpdatedState(isPinned)
                            val currentPinned by androidx.compose.runtime.rememberUpdatedState(pinned)
                            val swipeState = rememberSwipeToDismissBoxState(
                                positionalThreshold = { totalDistance -> totalDistance * 0.45f },
                                confirmValueChange = { value ->
                                    if (!currentIsHidden && value == SwipeToDismissBoxValue.EndToStart) {
                                        toggleHiddenKey(currentItemKey)
                                        if (!currentPinned.isNullOrBlank() && currentIsPinned) {
                                            onPinBadge(null)
                                        } else {
                                            onForceRefreshBadges()
                                        }
                                    } else if (currentIsHidden && value == SwipeToDismissBoxValue.StartToEnd) {
                                        toggleHiddenKey(currentItemKey)
                                        onForceRefreshBadges()
                                    }
                                    false
                                }
                            )

                            SwipeToDismissBox(
                                state = swipeState,
                                enableDismissFromStartToEnd = isHidden,
                                enableDismissFromEndToStart = !isHidden,
                                backgroundContent = {
                                    val isSwiping = swipeState.dismissDirection != SwipeToDismissBoxValue.Settled
                                    val progress = if (isSwiping) swipeState.progress.coerceIn(0f, 1f) else 0f
                                    val iconScale = 0.7f + 0.35f * progress
                                    Box(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .clip(RoundedCornerShape(10.dp))
                                            .background(
                                                if (isSwiping) Color(0xFF202332).copy(alpha = 0.35f + 0.65f * progress)
                                                else Color.Transparent
                                            )
                                            .padding(horizontal = 16.dp),
                                        contentAlignment = if (isHidden) Alignment.CenterStart else Alignment.CenterEnd
                                    ) {
                                        if (isSwiping) {
                                            Icon(
                                                imageVector = if (isHidden) Icons.Rounded.Visibility else Icons.Rounded.VisibilityOff,
                                                contentDescription = if (isHidden) "Unhide" else "Hide",
                                                modifier = Modifier
                                                    .size(18.dp)
                                                    .graphicsLayer {
                                                        scaleX = iconScale
                                                        scaleY = iconScale
                                                        alpha = progress
                                                    },
                                                tint = if (isHidden) Color(0xFFC4A1FF) else Color(0xFFA2A6B8)
                                            )
                                        }
                                    }
                                }
                            ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(MinerColors.Panel)
                            ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .alpha(if (isHidden) 0.35f else if (isUnlinked) 0.72f else 1f)
                                    .clickable {
                                        if (isUnlinked) {
                                            val url = item.accountLinkUrl.ifBlank { "https://www.twitch.tv/drops/campaigns" }
                                            val intent = Intent(context, LinkAccountActivity::class.java).apply {
                                                putExtra(LinkAccountActivity.EXTRA_URL, url)
                                            }
                                            linkAccountLauncher.launch(intent)
                                        } else {
                                            onPinBadge(if (isPinned) null else item.badgeName)
                                            onToggleEligible()
                                        }
                                    }
                                    .padding(horizontal = 8.dp, vertical = 9.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                if (!item.badgeImageUrl.isNullOrBlank()) {
                                    AsyncImage(
                                        model = item.badgeImageUrl,
                                        contentDescription = item.badgeName,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier
                                            .size(36.dp)
                                            .clip(RoundedCornerShape(10.dp))
                                    )
                                } else {
                                    Box(
                                        modifier = Modifier
                                            .size(36.dp)
                                            .clip(RoundedCornerShape(10.dp))
                                            .background(MinerColors.TwitchViolet.copy(alpha = 0.14f)),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.WorkspacePremium,
                                            contentDescription = null,
                                            modifier = Modifier.size(18.dp),
                                            tint = MinerColors.TwitchVioletGlow
                                        )
                                    }
                                }
                                Spacer(modifier = Modifier.width(10.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = item.badgeName,
                                        color = MinerColors.TextPrimary,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    val gameSubtitle = item.gameName.ifBlank { item.campaignName }
                                    if (gameSubtitle.isNotBlank()) {
                                        Spacer(modifier = Modifier.height(1.dp))
                                        Text(
                                            text = gameSubtitle,
                                            color = MinerColors.TextSecondary,
                                            fontSize = 11.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                                Spacer(modifier = Modifier.width(8.dp))
                                if (isUnlinked && !isHidden) {
                                    Icon(
                                        imageVector = Icons.Rounded.WarningAmber,
                                        contentDescription = "Account not linked",
                                        modifier = Modifier.size(15.dp),
                                        tint = amber
                                    )
                                    Spacer(modifier = Modifier.width(5.dp))
                                } else if (isExpiringSoon && !isHidden) {
                                    Icon(
                                        imageVector = Icons.Rounded.Schedule,
                                        contentDescription = "Expiring within 24 hours",
                                        modifier = Modifier.size(14.dp),
                                        tint = Color(0xFFF87171)
                                    )
                                    Spacer(modifier = Modifier.width(5.dp))
                                }
                                val shownMinutes = if (isActiveRow && !isUnlinked && active != null && active.remainingMinutes > 0) {
                                    active.remainingMinutes
                                } else {
                                    item.requiredMinutes
                                }
                                Text(
                                    text = "${shownMinutes}m",
                                    color = if (isHighlighted && !isUnlinked) Color(0xFFC4A1FF) else MinerColors.TextSecondary,
                                    fontSize = 11.sp,
                                    fontWeight = if (isHighlighted && !isUnlinked) FontWeight.SemiBold else FontWeight.Medium
                                )
                            }
                            }
                            }

                            if (index < sortedEligible.lastIndex) {
                                val next = sortedEligible[index + 1]
                                val nextHidden = "${next.campaignName}::${next.badgeName}" in hiddenKeys
                                val isGroupBoundary = isHidden != nextHidden || item.isDrop != next.isDrop || item.isLinked != next.isLinked
                                if (isGroupBoundary) {
                                    HorizontalDivider(
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp),
                                        thickness = 1.dp,
                                        color = Color(0xFF32364A)
                                    )
                                } else {
                                    HorizontalDivider(
                                        thickness = 0.5.dp,
                                        color = Color(0xFF202332)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun isEndingWithin24Hours(endsAtIso: String): Boolean {
    if (endsAtIso.isBlank()) return false
    return runCatching {
        val endsMs = java.time.Instant.parse(endsAtIso).toEpochMilli()
        val diffMs = endsMs - System.currentTimeMillis()
        diffMs in 1L..(24L * 60L * 60L * 1000L)
    }.getOrDefault(false)
}

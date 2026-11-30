package com.lootly.app.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.VerticalAlignBottom
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lootly.app.data.model.LogEntry
import com.lootly.app.data.model.LogLevel
import com.lootly.app.ui.theme.MinerColors
import kotlinx.coroutines.flow.distinctUntilChanged

@Composable
fun LiveMinerConsoleCard(
    logs: List<LogEntry>,
    onClearLogs: () -> Unit,
    modifier: Modifier = Modifier
) {
    var autoScroll by remember { mutableStateOf(true) }
    val listState = rememberLazyListState()
    val clipboard = LocalClipboardManager.current

    LaunchedEffect(logs.size, autoScroll) {
        if (autoScroll && logs.isNotEmpty()) {
            listState.animateScrollToItem(logs.lastIndex)
        }
    }

    // When the console is resized (e.g. Eligible accordion folding/unfolding above it),
    // immediately re-pin to the newest log line instead of waiting for the next one.
    LaunchedEffect(autoScroll) {
        snapshotFlow { listState.layoutInfo.viewportSize.height }
            .distinctUntilChanged()
            .collect {
                val total = listState.layoutInfo.totalItemsCount
                if (autoScroll && total > 0) {
                    listState.scrollToItem(total - 1)
                }
            }
    }

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        color = MinerColors.Panel,
        border = BorderStroke(1.dp, MinerColors.Hairline)
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Rounded.Terminal,
                    contentDescription = "Console",
                    modifier = Modifier.size(19.dp),
                    tint = Color(0xFFC4A1FF)
                )

                Spacer(modifier = Modifier.weight(1f))

                IconButton(
                    onClick = { autoScroll = !autoScroll },
                    modifier = Modifier.size(28.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.VerticalAlignBottom,
                        contentDescription = "Toggle auto-scroll",
                        modifier = Modifier.size(16.dp),
                        tint = if (autoScroll) MinerColors.LiveMint else MinerColors.TextMuted
                    )
                }
                IconButton(
                    onClick = {
                        val text = logs.joinToString("\n") {
                            "${it.timestamp} [${it.category}] ${it.message}"
                        }
                        clipboard.setText(AnnotatedString(text))
                    },
                    modifier = Modifier.size(28.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.ContentCopy,
                        contentDescription = "Copy logs",
                        modifier = Modifier.size(15.dp),
                        tint = MinerColors.TextSecondary
                    )
                }
                IconButton(
                    onClick = onClearLogs,
                    modifier = Modifier.size(28.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.DeleteSweep,
                        contentDescription = "Clear logs",
                        modifier = Modifier.size(16.dp),
                        tint = MinerColors.TextSecondary
                    )
                }
            }

            HorizontalDivider(
                thickness = 1.dp,
                color = Color(0xFF202230)
            )

            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                        if (logs.isEmpty()) {
                            item {
                                Text(
                                    text = "Waiting for miner engine logs…",
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 11.sp,
                                    color = MinerColors.TextMuted,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        } else {
                            items(logs, key = { it.id }) { entry ->
                                val (tag, tagColor) = when (entry.level) {
                                    LogLevel.ERROR -> "ERR" to Color(0xFFF87171)
                                    LogLevel.WARN -> "WRN" to Color(0xFFF5A623)
                                    LogLevel.EVENT -> "DRP" to Color(0xFFC4A1FF)
                                    LogLevel.INFO -> "INF" to Color(0xFF56CCF2)
                                    LogLevel.DEBUG -> "DBG" to MinerColors.TextMuted
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = entry.timestamp,
                                        color = Color(0xFF565A6E),
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 11.sp,
                                        lineHeight = 16.sp,
                                        maxLines = 1,
                                        modifier = Modifier.width(58.dp)
                                    )
                                    Text(
                                        text = tag,
                                        color = tagColor,
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 11.sp,
                                        lineHeight = 16.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        modifier = Modifier.width(36.dp)
                                    )
                                    Text(
                                        text = entry.message,
                                        color = Color(0xFFD4D7E3),
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 11.sp,
                                        lineHeight = 16.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

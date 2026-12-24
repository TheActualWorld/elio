package dev.world.miniaimp.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.FileOpen
import androidx.compose.material.icons.rounded.MyLocation
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.world.miniaimp.playback.MiniAimpUiState
import dev.world.miniaimp.ui.components.ObsidianPillButton
import dev.world.miniaimp.ui.components.ObsidianTextChip
import dev.world.miniaimp.ui.components.formatTime
import dev.world.miniaimp.ui.theme.JetBrainsMono
import dev.world.miniaimp.ui.theme.Obsidian
import kotlinx.coroutines.launch

@Composable
fun LyricsTab(
    state: MiniAimpUiState,
    offsetMs: Long,
    onSeekToSec: (Double) -> Unit,
    onRefreshLyrics: () -> Unit,
    onAdjustOffset: (Long) -> Unit,
    onResetOffset: () -> Unit,
    onOpenPasteDialog: () -> Unit,
    onPickLrcFile: () -> Unit,
) {
    val res = state.lyricsResult
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()

    fun jumpToCurrent() {
        val idx = state.currentLyricIndex
        if (res.synced && idx in res.lines.indices) {
            scope.launch {
                listState.animateScrollToItem((idx - 3).coerceAtLeast(0))
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // Header Row
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            val statusLabel = when {
                state.lyricsLoading -> "Fetching lyrics..."
                res.found && res.synced -> "Synced Lyrics"
                res.found -> "Plain Lyrics"
                else -> "No Lyrics"
            }
            Text(
                text = statusLabel,
                fontFamily = JetBrainsMono,
                fontWeight = FontWeight.Bold,
                fontSize = 13.sp,
                color = Obsidian.TextPrimary,
            )

            val matched = listOf(res.matchedArtist, res.matchedTitle).filter { it.isNotBlank() }.joinToString(" - ")
            Text(
                text = if (matched.isNotBlank()) "· $matched" else "",
                fontFamily = JetBrainsMono,
                fontSize = 11.sp,
                color = Obsidian.TextMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )

            if (res.synced && state.currentLyricIndex >= 0) {
                ObsidianPillButton(onClick = ::jumpToCurrent, active = true) {
                    Icon(Icons.Rounded.MyLocation, null, tint = Obsidian.TextBright, modifier = Modifier.size(13.dp))
                    Text(
                        text = "Current Lyric",
                        fontFamily = JetBrainsMono,
                        fontSize = 11.sp,
                        color = Obsidian.TextBright,
                    )
                }
            }

            ObsidianPillButton(onClick = onRefreshLyrics, contentPadding = PaddingValues(7.dp)) {
                Icon(Icons.Rounded.Refresh, "Refresh", tint = Obsidian.TextSecondary, modifier = Modifier.size(15.dp))
            }
        }

        // Sync Offset & LRC Tools Strip
        if (state.currentTrack != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (res.synced) {
                    ObsidianTextChip(label = "-0.5s", onClick = { onAdjustOffset(-500L) })
                    val secStr = "%+.1fs".format(offsetMs / 1000.0)
                    ObsidianTextChip(
                        label = if (offsetMs == 0L) "Sync 0.0s" else "$secStr ↺",
                        active = offsetMs != 0L,
                        onClick = onResetOffset,
                    )
                    ObsidianTextChip(label = "+0.5s", onClick = { onAdjustOffset(500L) })
                }
                ObsidianPillButton(onClick = onPickLrcFile) {
                    Icon(Icons.Rounded.FileOpen, null, tint = Obsidian.TextSecondary, modifier = Modifier.size(13.dp))
                    Text(".lrc", fontFamily = JetBrainsMono, fontSize = 11.sp, maxLines = 1, softWrap = false, color = Obsidian.TextSecondary)
                }
                ObsidianPillButton(onClick = onOpenPasteDialog) {
                    Icon(Icons.Rounded.EditNote, null, tint = Obsidian.TextSecondary, modifier = Modifier.size(14.dp))
                    Text("Edit", fontFamily = JetBrainsMono, fontSize = 11.sp, maxLines = 1, softWrap = false, color = Obsidian.TextSecondary)
                }
            }
        }

        // Lyrics Box (manual scroll only, zero auto-scroll jump)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .clip(RoundedCornerShape(6.dp))
                .background(Obsidian.BgCard)
                .border(1.dp, Obsidian.BorderDim, RoundedCornerShape(6.dp)),
        ) {
            when {
                state.lyricsLoading -> {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(
                            text = "Searching LRCLIB...",
                            fontFamily = JetBrainsMono,
                            fontSize = 12.sp,
                            color = Obsidian.TextSecondary,
                        )
                    }
                }
                !res.found || res.lines.isEmpty() -> {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(24.dp),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            text = if (state.currentTrack != null) "No lyrics found for this track" else "Play a track to load lyrics",
                            fontFamily = JetBrainsMono,
                            fontSize = 12.sp,
                            color = Obsidian.TextSecondary,
                            textAlign = TextAlign.Center,
                        )
                        if (state.currentTrack != null) {
                            Spacer(Modifier.height(10.dp))
                            ObsidianTextChip(label = "Paste Lyrics / .LRC", onClick = onOpenPasteDialog)
                        }
                    }
                }
                else -> {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(8.dp),
                        verticalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        itemsIndexed(res.lines) { index, line ->
                            val isSyncedLine = line.timeSec >= 0.0
                            val isActive = res.synced && index == state.currentLyricIndex
                            val isPast = res.synced && state.currentLyricIndex >= 0 && index < state.currentLyricIndex

                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(5.dp))
                                    .background(if (isActive) Obsidian.ItemActiveBg else Obsidian.BgCard)
                                    .border(
                                        1.dp,
                                        if (isActive) Obsidian.BorderBright else Obsidian.BgCard,
                                        RoundedCornerShape(5.dp),
                                    )
                                    .clickable(enabled = isSyncedLine) {
                                        val target = (line.timeSec - (offsetMs / 1000.0)).coerceAtLeast(0.0)
                                        onSeekToSec(target)
                                    }
                                    .padding(horizontal = 10.dp, vertical = 9.dp),
                                verticalAlignment = Alignment.Top,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                if (isActive) {
                                    Box(
                                        modifier = Modifier
                                            .width(3.dp)
                                            .height(18.dp)
                                            .clip(RoundedCornerShape(2.dp))
                                            .background(Obsidian.TextBright),
                                    )
                                }

                                if (isSyncedLine) {
                                    Text(
                                        text = formatTime(line.timeSec),
                                        fontFamily = JetBrainsMono,
                                        fontSize = 10.sp,
                                        color = if (isActive) Obsidian.TextSecondary else Obsidian.TextMuted,
                                        modifier = Modifier.padding(top = 2.dp),
                                    )
                                }

                                Text(
                                    text = line.text,
                                    fontFamily = JetBrainsMono,
                                    fontWeight = if (isActive) FontWeight.Bold else FontWeight.Normal,
                                    fontSize = if (isActive) 14.sp else 12.sp,
                                    color = when {
                                        isActive -> Obsidian.TextBright
                                        isPast -> Obsidian.TextMuted
                                        else -> Obsidian.TextPrimary
                                    },
                                    modifier = Modifier
                                        .weight(1f)
                                        .alpha(if (isActive) 1f else if (isPast) 0.55f else 0.88f),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

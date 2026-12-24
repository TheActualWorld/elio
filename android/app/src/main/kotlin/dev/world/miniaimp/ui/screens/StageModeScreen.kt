package dev.world.miniaimp.ui.screens

import android.os.Build
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.world.miniaimp.data.ArtworkLoader
import dev.world.miniaimp.playback.MiniAimpUiState
import dev.world.miniaimp.ui.components.ObsidianLinearSlider
import dev.world.miniaimp.ui.components.ObsidianTextChip
import dev.world.miniaimp.ui.components.formatTime
import dev.world.miniaimp.ui.theme.JetBrainsMono
import dev.world.miniaimp.ui.theme.Obsidian
import kotlin.math.abs

/**
 * Full-screen Apple Music Stage Mode mirroring desktop Elio stage_view.py:
 * - Ambient blurred album art backdrop + obsidian radial vignette
 * - Squircle artwork with play/pause spring bounce
 * - Live 32-band PCM FFT spectrum
 * - Depth-faded synced lyrics with tap-to-seek and -0.5s/+0.5s offset pills
 */
@Composable
fun StageModeDialog(
    state: MiniAimpUiState,
    fftBands: FloatArray,
    offsetMs: Long,
    onDismiss: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onSeekToSec: (Double) -> Unit,
    onScrubStart: () -> Unit,
    onScrubChange: (Float) -> Unit,
    onScrubEnd: (Float) -> Unit,
    onAdjustOffset: (Long) -> Unit,
    onResetOffset: () -> Unit,
    onRefreshLyrics: () -> Unit,
) {
    val track = state.currentTrack
    var remoteArt by remember(track?.artworkUrl) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(track?.artworkUrl) {
        val url = track?.artworkUrl.orEmpty()
        remoteArt = if (url.isNotBlank()) ArtworkLoader.load(url) else null
    }
    val artBitmap = state.currentTrackArt?.asImageBitmap() ?: remoteArt

    val artScale by animateFloatAsState(
        targetValue = if (state.isPlaying) 1.03f else 0.96f,
        animationSpec = spring(dampingRatio = 0.65f, stiffness = Spring.StiffnessMediumLow),
        label = "artScale",
    )

    val listState = rememberLazyListState()
    LaunchedEffect(state.currentLyricIndex, state.lyricsResult.lines.size) {
        val idx = state.currentLyricIndex
        if (idx >= 0 && state.settings.lyricsAutoScroll && idx < state.lyricsResult.lines.size) {
            listState.animateScrollToItem((idx - 2).coerceAtLeast(0))
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Obsidian.BgVoid),
        ) {
            // Ambient blurred album-art glow backdrop
            if (artBitmap != null && state.settings.ambientGlow) {
                val blurMod = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    Modifier.fillMaxSize().blur(48.dp).alpha(0.32f)
                } else {
                    Modifier.fillMaxSize().alpha(0.18f)
                }
                Image(
                    bitmap = artBitmap,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = blurMod,
                )
            }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            listOf(
                                Color.Black.copy(alpha = 0.55f),
                                Color.Black.copy(alpha = 0.72f),
                                Color.Black.copy(alpha = 0.92f),
                            )
                        )
                    )
            )

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .systemBarsPadding()
                    .padding(horizontal = 18.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                // Header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = if (state.lyricsResult.synced) {
                            "STAGE · ${state.lyricsResult.source.uppercase()}"
                        } else {
                            "STAGE MODE"
                        },
                        fontFamily = JetBrainsMono,
                        fontWeight = FontWeight.Bold,
                        fontSize = 11.sp,
                        color = Obsidian.TextSecondary,
                    )
                    Spacer(Modifier.weight(1f))
                    ObsidianTextChip(label = "-0.5s", active = false, onClick = { onAdjustOffset(-500L) })
                    ObsidianTextChip(
                        label = "%+.1fs".format(offsetMs / 1000.0),
                        active = offsetMs != 0L,
                        onClick = onResetOffset,
                    )
                    ObsidianTextChip(label = "+0.5s", active = false, onClick = { onAdjustOffset(500L) })
                    IconButton(onClick = onRefreshLyrics, modifier = Modifier.size(30.dp)) {
                        Icon(Icons.Rounded.Refresh, null, tint = Obsidian.TextSecondary, modifier = Modifier.size(16.dp))
                    }
                    ObsidianTextChip(label = "Exit", active = true, onClick = onDismiss)
                }

                // Squircle Artwork + Title
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(172.dp)
                            .scale(artScale)
                            .clip(RoundedCornerShape(18.dp))
                            .background(Obsidian.BgCard)
                            .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(18.dp)),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (artBitmap != null) {
                            Image(
                                bitmap = artBitmap,
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize(),
                            )
                        } else {
                            Icon(Icons.Rounded.MusicNote, null, tint = Obsidian.TextMuted, modifier = Modifier.size(56.dp))
                        }
                    }

                    Text(
                        text = track?.title ?: "No Track Loaded",
                        fontFamily = JetBrainsMono,
                        fontWeight = FontWeight.Bold,
                        fontSize = 16.sp,
                        color = Obsidian.TextBright,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = listOfNotNull(
                            track?.artist?.takeIf { it.isNotBlank() },
                            track?.album?.takeIf { it.isNotBlank() },
                        ).joinToString(" • ").ifBlank { "Elio" },
                        fontFamily = JetBrainsMono,
                        fontSize = 11.sp,
                        color = Obsidian.TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                // Live 32-band FFT Spectrum
                val barColor = Obsidian.Accent
                Canvas(modifier = Modifier.fillMaxWidth().height(32.dp)) {
                    val count = fftBands.size.coerceAtLeast(24)
                    val gap = 3f
                    val bw = ((size.width - gap * (count - 1)) / count).coerceAtLeast(2f)
                    for (i in 0 until count) {
                        val amp = if (state.isPlaying && state.settings.liveFft) fftBands[i].coerceIn(0.06f, 1.0f) else 0.08f
                        val bh = size.height * amp
                        drawRoundRect(
                            color = barColor.copy(alpha = if (state.isPlaying) (0.4f + 0.55f * amp) else 0.22f),
                            topLeft = Offset(i * (bw + gap), size.height - bh),
                            size = Size(bw, bh),
                            cornerRadius = CornerRadius(2f, 2f),
                        )
                    }
                }

                // Depth-Faded Synced Lyrics
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(Color(0x660A0A0A))
                        .border(1.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(14.dp))
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    val lines = state.lyricsResult.lines
                    if (lines.isEmpty()) {
                        Text(
                            text = if (state.lyricsLoading) "Loading lyrics..." else "No lyrics found",
                            fontFamily = JetBrainsMono,
                            fontSize = 13.sp,
                            color = Obsidian.TextMuted,
                        )
                    } else {
                        LazyColumn(
                            state = listState,
                            modifier = Modifier.fillMaxSize(),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                            contentPadding = PaddingValues(vertical = 24.dp),
                        ) {
                            itemsIndexed(lines) { index, line ->
                                val dist = if (state.currentLyricIndex >= 0) abs(index - state.currentLyricIndex) else 3
                                val isActive = state.currentLyricIndex == index
                                val lineAlpha = when {
                                    isActive -> 1.0f
                                    dist == 1 -> 0.65f
                                    dist == 2 -> 0.40f
                                    else -> 0.20f
                                }
                                val fontSize = if (isActive) 16.sp else if (dist == 1) 13.sp else 12.sp
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(if (isActive) Color.White.copy(alpha = 0.08f) else Color.Transparent)
                                        .clickable(enabled = line.timeSec >= 0.0) {
                                            val target = (line.timeSec - offsetMs / 1000.0).coerceAtLeast(0.0)
                                            onSeekToSec(target)
                                        }
                                        .padding(horizontal = 10.dp, vertical = 6.dp),
                                ) {
                                    Text(
                                        text = line.text,
                                        fontFamily = JetBrainsMono,
                                        fontWeight = if (isActive) FontWeight.Bold else FontWeight.Normal,
                                        fontSize = fontSize,
                                        color = Obsidian.TextBright.copy(alpha = lineAlpha),
                                        textAlign = TextAlign.Center,
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                }
                            }
                        }
                    }
                }

                // Scrubber + Transport
                val progress = if (state.durationSec > 0.0) (state.positionSec / state.durationSec).toFloat().coerceIn(0f, 1f) else 0f
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    ObsidianLinearSlider(
                        valueFraction = progress,
                        onValueChange = { f -> onScrubStart(); onScrubChange(f) },
                        onDragEnd = onScrubEnd,
                    )
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(formatTime(state.positionSec), fontFamily = JetBrainsMono, fontSize = 10.sp, color = Obsidian.TextSecondary)
                        Text(formatTime(state.durationSec), fontFamily = JetBrainsMono, fontSize = 10.sp, color = Obsidian.TextSecondary)
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = onPrevious, modifier = Modifier.size(48.dp)) {
                        Icon(Icons.Rounded.SkipPrevious, null, tint = Obsidian.TextBright, modifier = Modifier.size(28.dp))
                    }
                    Spacer(Modifier.width(18.dp))
                    Surface(
                        onClick = onTogglePlayPause,
                        shape = CircleShape,
                        color = Obsidian.Accent,
                        border = BorderStroke(1.dp, Obsidian.Accent),
                        modifier = Modifier.size(54.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = if (state.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                contentDescription = null,
                                tint = Obsidian.TextOnAccent,
                                modifier = Modifier.size(28.dp),
                            )
                        }
                    }
                    Spacer(Modifier.width(18.dp))
                    IconButton(onClick = onNext, modifier = Modifier.size(48.dp)) {
                        Icon(Icons.Rounded.SkipNext, null, tint = Obsidian.TextBright, modifier = Modifier.size(28.dp))
                    }
                }
            }
        }
    }
}

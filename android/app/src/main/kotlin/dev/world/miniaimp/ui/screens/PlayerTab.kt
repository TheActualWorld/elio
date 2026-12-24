package dev.world.miniaimp.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Lyrics
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.RepeatOne
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.foundation.Canvas
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode as AnimRepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.text.style.TextAlign
import kotlin.math.sin
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.world.miniaimp.model.RepeatMode
import dev.world.miniaimp.playback.MiniAimpUiState
import dev.world.miniaimp.ui.components.ObsidianCard
import dev.world.miniaimp.ui.components.ObsidianLinearSlider
import dev.world.miniaimp.ui.components.ObsidianPillButton
import dev.world.miniaimp.ui.components.ObsidianTextChip
import dev.world.miniaimp.ui.components.formatTime
import dev.world.miniaimp.ui.theme.JetBrainsMono
import dev.world.miniaimp.ui.theme.Obsidian
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
fun PlayerTab(
    state: MiniAimpUiState,
    onTogglePlayPause: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onToggleShuffle: () -> Unit,
    onCycleRepeat: () -> Unit,
    onScrubStart: () -> Unit,
    onScrubChange: (Float) -> Unit,
    onScrubEnd: (Float) -> Unit,
    onSpeedChange: (Float) -> Unit,
    onResetSpeed: () -> Unit,
    onTogglePitchLock: () -> Unit,
    onVolumeChange: (Int) -> Unit,
    onToggleMute: () -> Unit,
    onToggleVolumeMode: () -> Unit,
    onToggleFavorite: (Long) -> Unit,
    onOpenLyrics: () -> Unit,
    onStop: () -> Unit = {},
    onToggleAbLoop: () -> Unit = {},
    onToggleStageMode: () -> Unit = {},
    onOpenEq: () -> Unit = {},
    onOpenQueue: () -> Unit = {},
    fftBands: FloatArray = FloatArray(32),
) {
    val track = state.currentTrack
    val isFav = track != null && track.id in state.library.favoriteIds
    val progress = if (state.durationSec > 0.0) {
        (state.positionSec / state.durationSec).toFloat().coerceIn(0f, 1f)
    } else 0f

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // Now Playing Card
        ObsidianCard(
            containerColor = Obsidian.BgElevated,
            borderColor = Obsidian.BorderDim,
            padding = PaddingValues(14.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(62.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(Obsidian.BgCard)
                        .border(1.dp, Obsidian.BorderBase, RoundedCornerShape(6.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    val art = state.currentTrackArt
                    if (art != null) {
                        Image(
                            bitmap = art.asImageBitmap(),
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                    } else {
                        Icon(
                            imageVector = if (state.isPlaying) Icons.Rounded.GraphicEq else Icons.Rounded.MusicNote,
                            contentDescription = null,
                            tint = Obsidian.TextBright,
                            modifier = Modifier.size(28.dp),
                        )
                    }
                }

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    val idxPrefix = if (state.currentQueueIndex >= 0) "#${state.currentQueueIndex + 1} " else ""
                    Text(
                        text = idxPrefix + (track?.title ?: "No Track Loaded"),
                        fontFamily = JetBrainsMono,
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp,
                        color = Obsidian.TextBright,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                        Text(
                        text = buildString {
                            append(track?.artist ?: "Elio")
                            if (!track?.album.isNullOrBlank()) {
                                append(" • ")
                                append(track?.album)
                            }
                        },
                        fontFamily = JetBrainsMono,
                        fontSize = 11.sp,
                        color = Obsidian.TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (track != null) {
                        Text(
                            text = "${state.resolvePlaylistName(state.playingPlaylistId)} • ${track.folderName}",
                            fontFamily = JetBrainsMono,
                            fontSize = 10.sp,
                            color = Obsidian.TextMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                if (track != null) {
                    IconButton(onClick = { onToggleFavorite(track.id) }) {
                        Icon(
                            imageVector = if (isFav) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                            contentDescription = "Favorite",
                            tint = if (isFav) Obsidian.TextBright else Obsidian.TextMuted,
                        )
                    }
                }
            }

            // Clickable 1-line Live Lyric Strip
            if (state.currentLyricText.isNotBlank() || state.lyricsResult.found) {
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(6.dp))
                        .background(Obsidian.BgCard)
                        .border(1.dp, Obsidian.BorderDim, RoundedCornerShape(6.dp))
                        .clickable(onClick = onOpenLyrics)
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Lyrics,
                        contentDescription = null,
                        tint = Obsidian.TextMuted,
                        modifier = Modifier.size(14.dp),
                    )
                    Text(
                        text = state.currentLyricText.ifBlank { "Tap to view lyrics" },
                        fontFamily = JetBrainsMono,
                        fontSize = 11.sp,
                        color = if (state.currentLyricText.isNotBlank()) Obsidian.TextPrimary else Obsidian.TextMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                }
            }

            Spacer(Modifier.height(10.dp))

            // Scrubber & Timestamps
            ObsidianLinearSlider(
                valueFraction = progress,
                onValueChange = onScrubChange,
                onDragStart = onScrubStart,
                onDragEnd = onScrubEnd,
                trackHeight = 6.dp,
                thumbSize = 14.dp,
            )
            Row(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = formatTime(state.positionSec),
                    fontFamily = JetBrainsMono,
                    fontSize = 10.sp,
                    color = Obsidian.TextMuted,
                )
                Spacer(Modifier.weight(1f))
                Text(
                    text = formatTime(state.durationSec),
                    fontFamily = JetBrainsMono,
                    fontSize = 10.sp,
                    color = Obsidian.TextMuted,
                )
            }

            Spacer(Modifier.height(8.dp))

            // Transport Controls
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceEvenly,
            ) {
                ObsidianPillButton(
                    onClick = onToggleShuffle,
                    active = state.settings.shuffle,
                    contentPadding = PaddingValues(10.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Shuffle,
                        contentDescription = "Shuffle",
                        tint = if (state.settings.shuffle) Obsidian.TextBright else Obsidian.TextMuted,
                        modifier = Modifier.size(18.dp),
                    )
                }

                ObsidianPillButton(
                    onClick = onPrevious,
                    contentPadding = PaddingValues(12.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.SkipPrevious,
                        contentDescription = "Previous",
                        tint = Obsidian.TextPrimary,
                        modifier = Modifier.size(22.dp),
                    )
                }

                Surface(
                    onClick = onTogglePlayPause,
                    shape = CircleShape,
                    color = Obsidian.Accent,
                    modifier = Modifier.size(52.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = if (state.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                            contentDescription = "Play/Pause",
                            tint = Obsidian.TextOnAccent,
                            modifier = Modifier.size(28.dp),
                        )
                    }
                }

                ObsidianPillButton(
                    onClick = onNext,
                    contentPadding = PaddingValues(12.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.SkipNext,
                        contentDescription = "Next",
                        tint = Obsidian.TextPrimary,
                        modifier = Modifier.size(22.dp),
                    )
                }

                val repeatActive = state.settings.repeatMode != RepeatMode.OFF
                ObsidianPillButton(
                    onClick = onCycleRepeat,
                    active = repeatActive,
                    contentPadding = PaddingValues(10.dp),
                ) {
                    Icon(
                        imageVector = if (state.settings.repeatMode == RepeatMode.ONE) Icons.Rounded.RepeatOne else Icons.Rounded.Repeat,
                        contentDescription = "Repeat",
                        tint = if (repeatActive) Obsidian.TextBright else Obsidian.TextMuted,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }

            Spacer(Modifier.height(8.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ObsidianTextChip(label = "Stop", onClick = onStop)
                val abLabel = when {
                    state.abLoopA != null && state.abLoopB != null -> "A↔B"
                    state.abLoopA != null -> "A.."
                    else -> "A-B"
                }
                ObsidianTextChip(
                    label = abLabel,
                    active = state.abLoopA != null,
                    onClick = onToggleAbLoop,
                )
                ObsidianTextChip(
                    label = if (state.settings.eqEnabled) "EQ:ON" else "EQ",
                    active = state.settings.eqEnabled,
                    onClick = onOpenEq,
                )
                ObsidianTextChip(label = "Queue", onClick = onOpenQueue)
                ObsidianTextChip(
                    label = if (state.stageMode) "Compact" else "Stage",
                    active = state.stageMode,
                    onClick = onToggleStageMode,
                )
            }
        }

        // Stage Mode Card (big art + spectrum + live lyric)
        if (state.stageMode) {
            ObsidianCard(
                containerColor = Obsidian.BgVoid,
                borderColor = Obsidian.BorderBase,
                padding = PaddingValues(16.dp),
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(190.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(Obsidian.BgCard)
                            .border(1.dp, Obsidian.BorderBase, RoundedCornerShape(10.dp)),
                        contentAlignment = Alignment.Center,
                    ) {
                        val art = state.currentTrackArt
                        if (art != null) {
                            Image(
                                bitmap = art.asImageBitmap(),
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize(),
                            )
                        } else {
                            Icon(Icons.Rounded.MusicNote, null, tint = Obsidian.TextMuted, modifier = Modifier.size(56.dp))
                        }
                    }

                    // Real-time 32-band PCM FFT Spectrum Visualizer
                    val barColor = Obsidian.Accent
                    Canvas(modifier = Modifier.fillMaxWidth().height(34.dp)) {
                        val count = fftBands.size.coerceAtLeast(24)
                        val gap = 3f
                        val bw = ((size.width - gap * (count - 1)) / count).coerceAtLeast(2f)
                        for (i in 0 until count) {
                            val amp = if (state.isPlaying && state.settings.liveFft) {
                                fftBands[i].coerceIn(0.06f, 1.0f)
                            } else 0.08f
                            val bh = size.height * amp
                            drawRoundRect(
                                color = barColor.copy(alpha = if (state.isPlaying) (0.45f + 0.5f * amp) else 0.25f),
                                topLeft = Offset(i * (bw + gap), size.height - bh),
                                size = Size(bw, bh),
                                cornerRadius = CornerRadius(2f, 2f),
                            )
                        }
                    }

                    if (state.currentLyricText.isNotBlank()) {
                        Text(
                            text = state.currentLyricText,
                            fontFamily = JetBrainsMono,
                            fontWeight = FontWeight.Bold,
                            fontSize = 14.sp,
                            color = Obsidian.TextBright,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            }
        }

        // Playback Speed Card
        ObsidianCard(containerColor = Obsidian.BgElevated, borderColor = Obsidian.BorderDim) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Speed,
                    contentDescription = null,
                    tint = Obsidian.TextSecondary,
                    modifier = Modifier.size(15.dp),
                )
                Text(
                    text = "Speed",
                    fontFamily = JetBrainsMono,
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.sp,
                    color = Obsidian.TextPrimary,
                )
                Spacer(Modifier.weight(1f))
                ObsidianTextChip(
                    label = if (state.settings.pitchLocked) "PITCH LOCK" else "TAPE PITCH",
                    active = !state.settings.pitchLocked,
                    onClick = onTogglePitchLock,
                )
                val speedModified = abs(state.settings.speed - 1.0f) > 0.01f
                ObsidianTextChip(
                    label = "%.2fx%s".format(state.settings.speed, if (speedModified) " ↺" else ""),
                    active = speedModified,
                    onClick = onResetSpeed,
                )
            }

            Spacer(Modifier.height(6.dp))

            // 0.25x .. 3.00x (center mark at 1.00x)
            ObsidianLinearSlider(
                valueFraction = ((state.settings.speed - 0.25f) / 2.75f).coerceIn(0f, 1f),
                markerFraction = (1.0f - 0.25f) / 2.75f,
                onValueChange = { frac -> onSpeedChange(0.25f + frac * 2.75f) },
                onDragEnd = { frac -> onSpeedChange(0.25f + frac * 2.75f) },
            )

            Spacer(Modifier.height(4.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                listOf(0.75f, 1.00f, 1.25f, 1.50f, 2.00f, 2.50f, 3.00f).forEach { preset ->
                    val active = abs(state.settings.speed - preset) < 0.02f
                    Surface(
                        onClick = { onSpeedChange(preset) },
                        shape = RoundedCornerShape(5.dp),
                        color = if (active) Obsidian.ItemActiveBg else Obsidian.ItemBg,
                        border = BorderStroke(1.dp, if (active) Obsidian.BorderBright else Obsidian.BorderDim),
                        modifier = Modifier.weight(1f),
                    ) {
                        Box(
                            modifier = Modifier.padding(vertical = 6.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = "%.2gx".format(preset),
                                fontFamily = JetBrainsMono,
                                fontSize = 9.sp,
                                fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                                color = if (active) Obsidian.TextBright else Obsidian.TextSecondary,
                            )
                        }
                    }
                }
            }
        }

        // Volume Card
        ObsidianCard(containerColor = Obsidian.BgElevated, borderColor = Obsidian.BorderDim) {
            val volPct = state.displayVolumePercent
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = if (volPct == 0) Icons.AutoMirrored.Rounded.VolumeOff else Icons.AutoMirrored.Rounded.VolumeUp,
                    contentDescription = null,
                    tint = Obsidian.TextSecondary,
                    modifier = Modifier.size(15.dp),
                )
                Text(
                    text = "Volume",
                    fontFamily = JetBrainsMono,
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.sp,
                    color = Obsidian.TextPrimary,
                )
                Spacer(Modifier.weight(1f))
                ObsidianTextChip(
                    label = if (state.settings.useAppGain) "APP GAIN" else "SYS VOL",
                    active = state.settings.useAppGain,
                    onClick = onToggleVolumeMode,
                )
                ObsidianTextChip(
                    label = "$volPct%",
                    active = volPct == 0,
                    onClick = onToggleMute,
                )
            }

            Spacer(Modifier.height(6.dp))

            ObsidianLinearSlider(
                valueFraction = volPct / 100f,
                onValueChange = { frac -> onVolumeChange((frac * 100f).roundToInt()) },
                onDragEnd = { frac -> onVolumeChange((frac * 100f).roundToInt()) },
            )
        }
    }
}

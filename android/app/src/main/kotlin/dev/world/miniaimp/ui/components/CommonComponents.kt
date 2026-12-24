package dev.world.miniaimp.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.world.miniaimp.ui.theme.JetBrainsMono
import dev.world.miniaimp.ui.theme.Obsidian
import kotlin.math.roundToInt

fun formatTime(seconds: Double): String {
    if (seconds.isNaN() || seconds.isInfinite() || seconds < 0.0) return "0:00"
    val total = seconds.toInt()
    val hrs = total / 3600
    val mins = (total % 3600) / 60
    val secs = total % 60
    return if (hrs > 0) {
        "%d:%02d:%02d".format(hrs, mins, secs)
    } else {
        "%d:%02d".format(mins, secs)
    }
}

@Composable
fun ObsidianCard(
    modifier: Modifier = Modifier,
    containerColor: Color = Obsidian.BgCard,
    borderColor: Color = Obsidian.BorderDim,
    padding: PaddingValues = PaddingValues(12.dp),
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(
        modifier = modifier,
        color = containerColor,
        shape = RoundedCornerShape(8.dp),
        border = BorderStroke(1.dp, borderColor),
    ) {
        Column(modifier = Modifier.padding(padding), content = content)
    }
}

@Composable
fun ObsidianPillButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    active: Boolean = false,
    contentPadding: PaddingValues = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
    content: @Composable RowScope.() -> Unit,
) {
    val bg = if (active) Obsidian.ItemActiveBg else Obsidian.ItemBg
    val border = if (active) Obsidian.BorderBright else Obsidian.BorderDim
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(6.dp))
            .background(bg)
            .border(1.dp, border, RoundedCornerShape(6.dp))
            .clickable(onClick = onClick)
            .padding(contentPadding),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        content = content,
    )
}

@Composable
fun ObsidianTextChip(
    label: String,
    active: Boolean = false,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    ObsidianPillButton(onClick = onClick, active = active, modifier = modifier) {
        Text(
            text = label,
            fontFamily = JetBrainsMono,
            fontSize = 11.sp,
            fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
            color = if (active) Obsidian.TextBright else Obsidian.TextSecondary,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Custom draggable track matching desktop mini-aimp sharp obsidian sliders. */
@Composable
fun ObsidianLinearSlider(
    valueFraction: Float,
    onValueChange: (Float) -> Unit,
    onDragStart: () -> Unit = {},
    onDragEnd: (Float) -> Unit = {},
    markerFraction: Float? = null,
    trackHeight: Dp = 8.dp,
    thumbSize: Dp = 14.dp,
    modifier: Modifier = Modifier,
) {
    val clamped = valueFraction.coerceIn(0f, 1f)
    val latestOnChange by rememberUpdatedState(onValueChange)
    val latestOnStart by rememberUpdatedState(onDragStart)
    val latestOnEnd by rememberUpdatedState(onDragEnd)

    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .height(28.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        val widthPx = constraints.maxWidth.toFloat().coerceAtLeast(1f)
        val thumbPx = with(LocalDensity.current) { thumbSize.toPx() }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(28.dp)
                .pointerInput(widthPx) {
                    detectTapGestures { offset ->
                        val frac = (offset.x / widthPx).coerceIn(0f, 1f)
                        latestOnStart()
                        latestOnChange(frac)
                        latestOnEnd(frac)
                    }
                }
                .pointerInput(widthPx) {
                    var lastFrac = clamped
                    detectDragGestures(
                        onDragStart = { offset ->
                            lastFrac = (offset.x / widthPx).coerceIn(0f, 1f)
                            latestOnStart()
                            latestOnChange(lastFrac)
                        },
                        onDrag = { change, _ ->
                            change.consume()
                            lastFrac = (change.position.x / widthPx).coerceIn(0f, 1f)
                            latestOnChange(lastFrac)
                        },
                        onDragEnd = {
                            latestOnEnd(lastFrac)
                        },
                        onDragCancel = {
                            latestOnEnd(lastFrac)
                        },
                    )
                },
            contentAlignment = Alignment.CenterStart,
        ) {
            // Base Track
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(trackHeight)
                    .clip(RoundedCornerShape(3.dp))
                    .background(Obsidian.BgVoid)
                    .border(1.dp, Obsidian.BorderDim, RoundedCornerShape(3.dp)),
            ) {
                if (markerFraction != null) {
                    val markX = ((widthPx * markerFraction.coerceIn(0f, 1f)) - 1f).roundToInt()
                    Box(
                        modifier = Modifier
                            .offset { IntOffset(markX, 0) }
                            .width(2.dp)
                            .fillMaxHeight()
                            .background(Obsidian.BorderBright.copy(alpha = 0.65f)),
                    )
                }

                // Active Fill
                Box(
                    modifier = Modifier
                        .fillMaxWidth(clamped)
                        .fillMaxHeight()
                        .background(Obsidian.TextBright),
                )
            }

            // Rectangular Thumb
            val thumbOffsetX = ((clamped * widthPx) - (thumbPx / 2f))
                .coerceIn(0f, (widthPx - thumbPx).coerceAtLeast(0f))
                .roundToInt()
            Box(
                modifier = Modifier
                    .offset { IntOffset(thumbOffsetX, 0) }
                    .size(thumbSize)
                    .clip(RoundedCornerShape(3.dp))
                    .background(Obsidian.TextBright)
                    .border(1.dp, Obsidian.BgVoid, RoundedCornerShape(3.dp)),
            )
        }
    }
}

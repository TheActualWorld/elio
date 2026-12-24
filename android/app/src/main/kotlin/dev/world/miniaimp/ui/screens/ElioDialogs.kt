package dev.world.miniaimp.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.world.miniaimp.audio.ElioAudioEffects
import dev.world.miniaimp.playback.MiniAimpUiState
import dev.world.miniaimp.ui.components.ObsidianLinearSlider
import dev.world.miniaimp.ui.components.ObsidianTextChip
import dev.world.miniaimp.ui.theme.ElioThemes
import dev.world.miniaimp.ui.theme.JetBrainsMono
import dev.world.miniaimp.ui.theme.Obsidian
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun EqAndFxDialog(
    state: MiniAimpUiState,
    onDismiss: () -> Unit,
    onToggleEq: (Boolean) -> Unit,
    onPreampChange: (Float) -> Unit,
    onBandChange: (Int, Float) -> Unit,
    onSelectPreset: (String) -> Unit,
    onSavePreset: (String) -> Unit,
    onDeleteCustomPreset: (String) -> Unit,
    onResetFlat: () -> Unit,
    onBassBoostChange: (Int) -> Unit,
    onVirtualizerChange: (Int) -> Unit,
    onReverbChange: (Int) -> Unit,
    onSpeedChange: (Float) -> Unit,
    onTogglePitchLock: () -> Unit,
    onSleepTimer: (Int) -> Unit,
    onStereoEnhancerChange: (Int) -> Unit = {},
    onBalanceChange: (Float) -> Unit = {},
    onToggleVoiceRemover: (Boolean) -> Unit = {},
    onToggleSoftLimiter: (Boolean) -> Unit = {},
    onToggleAutoNormalize: (Boolean) -> Unit = {},
    onApplyQuickCombo: (Float, Boolean, Int, Int) -> Unit = { _, _, _, _ -> },
    onResetAllDsp: () -> Unit = {},
) {
    val s = state.settings
    var subTab by remember { mutableIntStateOf(0) } // 0=EQ, 1=FX, 2=Sleep
    var showSaveDialog by remember { mutableStateOf(false) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.95f)
                .fillMaxHeight(0.86f),
            shape = RoundedCornerShape(10.dp),
            color = Obsidian.BgSurface,
            border = BorderStroke(1.dp, Obsidian.BorderBase),
        ) {
            Column(modifier = Modifier.fillMaxSize().padding(12.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = "SOUND EFFECTS",
                        fontFamily = JetBrainsMono,
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp,
                        color = Obsidian.TextBright,
                    )
                    ObsidianTextChip(
                        label = if (s.eqEnabled) "EQ: ON" else "EQ: OFF",
                        active = s.eqEnabled,
                        onClick = { onToggleEq(!s.eqEnabled) },
                    )
                    ObsidianTextChip(
                        label = "Flat",
                        onClick = onResetFlat,
                    )
                    ObsidianTextChip(
                        label = "Reset All",
                        onClick = onResetAllDsp,
                    )
                    Spacer(Modifier.weight(1f))
                    IconButton(onClick = onDismiss, modifier = Modifier.size(28.dp)) {
                        Icon(Icons.Rounded.Close, null, tint = Obsidian.TextSecondary, modifier = Modifier.size(18.dp))
                    }
                }

                Spacer(Modifier.height(8.dp))

                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("20-Band EQ", "FX & Speed", "Sleep Timer").forEachIndexed { idx, label ->
                        ObsidianTextChip(
                            label = label,
                            active = subTab == idx,
                            onClick = { subTab = idx },
                        )
                    }
                }

                Spacer(Modifier.height(10.dp))

                when (subTab) {
                    0 -> {
                        val allPresetNames = remember(s.customEqPresets) {
                            s.customEqPresets.map { it.name } + ElioAudioEffects.DEFAULT_EQ_PRESETS.keys
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text("Preset:", fontFamily = JetBrainsMono, fontSize = 11.sp, color = Obsidian.TextSecondary)
                            Row(
                                modifier = Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                allPresetNames.forEach { name ->
                                    ObsidianTextChip(
                                        label = name,
                                        active = s.eqPresetName == name,
                                        onClick = { onSelectPreset(name) },
                                    )
                                }
                            }
                            ObsidianTextChip(label = "+Save", onClick = { showSaveDialog = true })
                            if (s.customEqPresets.any { it.name == s.eqPresetName }) {
                                ObsidianTextChip(
                                    label = "Del",
                                    onClick = { onDeleteCustomPreset(s.eqPresetName) },
                                )
                            }
                        }

                        Spacer(Modifier.height(8.dp))

                        EqCurveCanvas(
                            preampDb = s.eqPreampDb,
                            bands = s.eqBands,
                            enabled = s.eqEnabled,
                            modifier = Modifier.fillMaxWidth().height(88.dp),
                        )

                        Spacer(Modifier.height(8.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text("Preamp", fontFamily = JetBrainsMono, fontSize = 11.sp, color = Obsidian.TextSecondary)
                            ObsidianLinearSlider(
                                valueFraction = (s.eqPreampDb + 15f) / 30f,
                                onValueChange = { onPreampChange(it * 30f - 15f) },
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                text = "%+.1f dB".format(s.eqPreampDb),
                                fontFamily = JetBrainsMono,
                                fontSize = 11.sp,
                                color = Obsidian.TextBright,
                            )
                        }

                        Spacer(Modifier.height(8.dp))

                        val bands20 = (s.eqBands + List(20) { 0f }).take(20)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f)
                                .horizontalScroll(rememberScrollState())
                                .background(Obsidian.BgInput, RoundedCornerShape(6.dp))
                                .border(1.dp, Obsidian.BorderDim, RoundedCornerShape(6.dp))
                                .padding(horizontal = 8.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            bands20.forEachIndexed { idx, db ->
                                EqBandVerticalSlider(
                                    label = ElioAudioEffects.EQ_LABELS[idx],
                                    db = db,
                                    onDbChange = { onBandChange(idx, it) },
                                    modifier = Modifier.width(34.dp).fillMaxHeight(),
                                )
                            }
                        }
                    }

                    1 -> {
                        Column(
                            modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            FxSliderRow(
                                title = "Bass Boost",
                                valueText = "${(s.bassBoost / 10f).roundToInt()}%",
                                fraction = s.bassBoost / 1000f,
                                onChange = { onBassBoostChange((it * 1000f).roundToInt()) },
                            )
                            FxSliderRow(
                                title = "Stereo Enhancer",
                                valueText = "${s.stereoEnhancer}%",
                                fraction = s.stereoEnhancer / 100f,
                                onChange = { onStereoEnhancerChange((it * 100f).roundToInt()) },
                            )
                            val balLabel = when {
                                s.balance < -1f -> "L ${(-s.balance).roundToInt()}%"
                                s.balance > 1f -> "R ${s.balance.roundToInt()}%"
                                else -> "Center"
                            }
                            FxSliderRow(
                                title = "Balance",
                                valueText = balLabel,
                                fraction = ((s.balance + 100f) / 200f).coerceIn(0f, 1f),
                                onChange = { onBalanceChange(it * 200f - 100f) },
                            )

                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                ObsidianTextChip(
                                    label = if (s.softLimiter) "Soft Limiter: ON" else "Soft Limiter: OFF",
                                    active = s.softLimiter,
                                    onClick = { onToggleSoftLimiter(!s.softLimiter) },
                                )
                                ObsidianTextChip(
                                    label = if (s.autoNormalize) "Auto-Norm: ON" else "Auto-Norm: OFF",
                                    active = s.autoNormalize,
                                    onClick = { onToggleAutoNormalize(!s.autoNormalize) },
                                )
                                ObsidianTextChip(
                                    label = if (s.voiceRemover) "Voice Remover: ON" else "Voice Remover: OFF",
                                    active = s.voiceRemover,
                                    onClick = { onToggleVoiceRemover(!s.voiceRemover) },
                                )
                            }

                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text("Quick DSP Combos", fontFamily = JetBrainsMono, fontSize = 11.sp, color = Obsidian.TextSecondary)
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    ObsidianTextChip(label = "Normal (1.00x)", onClick = { onApplyQuickCombo(1.0f, true, 0, 0) })
                                    ObsidianTextChip(label = "Slowed + Reverb", onClick = { onApplyQuickCombo(0.85f, false, 3, 250) })
                                    ObsidianTextChip(label = "Nightcore (1.25x)", onClick = { onApplyQuickCombo(1.25f, false, 0, 0) })
                                    ObsidianTextChip(label = "Study 1.50x", onClick = { onApplyQuickCombo(1.50f, true, 0, 0) })
                                    ObsidianTextChip(label = "2.00x", onClick = { onApplyQuickCombo(2.0f, true, 0, 0) })
                                    ObsidianTextChip(label = "3.00x Max", onClick = { onApplyQuickCombo(3.0f, true, 0, 0) })
                                }
                            }

                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text("Reverb", fontFamily = JetBrainsMono, fontSize = 11.sp, color = Obsidian.TextSecondary)
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    ElioAudioEffects.REVERB_PRESETS.forEach { (presetId, label) ->
                                        ObsidianTextChip(
                                            label = label,
                                            active = s.reverbPreset == presetId,
                                            onClick = { onReverbChange(presetId) },
                                        )
                                    }
                                }
                            }

                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Text(
                                        text = "Speed: %.2fx".format(s.speed),
                                        fontFamily = JetBrainsMono,
                                        fontSize = 11.sp,
                                        color = Obsidian.TextBright,
                                    )
                                    ObsidianTextChip(
                                        label = if (s.pitchLocked) "Pitch: Lock" else "Pitch: Vinyl",
                                        active = s.pitchLocked,
                                        onClick = onTogglePitchLock,
                                    )
                                }
                                ObsidianLinearSlider(
                                    valueFraction = ((s.speed - 0.25f) / 2.75f).coerceIn(0f, 1f),
                                    onValueChange = { onSpeedChange(0.25f + it * 2.75f) },
                                        modifier = Modifier.fillMaxWidth(),
                                )
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    listOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 2.0f, 2.5f, 3.0f).forEach { sp ->
                                        ObsidianTextChip(
                                            label = "%.2fx".format(sp),
                                            active = kotlin.math.abs(s.speed - sp) < 0.02f,
                                            onClick = { onSpeedChange(sp) },
                                        )
                                    }
                                }
                            }
                        }
                    }

                    else -> {
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            val rem = state.sleepTimerRemainingSec
                            Text(
                                text = if (rem > 0) "Pausing in ${rem / 60}m ${rem % 60}s" else "Sleep timer is off",
                                fontFamily = JetBrainsMono,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold,
                                color = Obsidian.TextBright,
                            )
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                listOf(0 to "Off", 15 to "15m", 30 to "30m", 45 to "45m", 60 to "60m", 90 to "90m").forEach { (mins, lbl) ->
                                    ObsidianTextChip(
                                        label = lbl,
                                        active = (mins == 0 && rem == 0) || (mins > 0 && rem in ((mins - 1) * 60 + 1)..(mins * 60)),
                                        onClick = { onSleepTimer(mins) },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showSaveDialog) {
        var name by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showSaveDialog = false },
            containerColor = Obsidian.BgOverlay,
            title = { Text("Save EQ Preset", fontFamily = JetBrainsMono, fontSize = 14.sp, color = Obsidian.TextBright) },
            text = {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    singleLine = true,
                    placeholder = { Text("Preset name", fontFamily = JetBrainsMono, color = Obsidian.TextMuted) },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = Obsidian.BorderBright,
                        unfocusedBorderColor = Obsidian.BorderBase,
                        focusedTextColor = Obsidian.TextBright,
                        unfocusedTextColor = Obsidian.TextPrimary,
                    ),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    if (name.isNotBlank()) {
                        onSavePreset(name)
                        showSaveDialog = false
                    }
                }) { Text("Save", fontFamily = JetBrainsMono, color = Obsidian.TextBright) }
            },
            dismissButton = {
                TextButton(onClick = { showSaveDialog = false }) {
                    Text("Cancel", fontFamily = JetBrainsMono, color = Obsidian.TextMuted)
                }
            },
        )
    }
}

@Composable
private fun EqCurveCanvas(
    preampDb: Float,
    bands: List<Float>,
    enabled: Boolean,
    modifier: Modifier = Modifier,
) {
    val bgColor = Obsidian.BgInput
    val borderColor = Obsidian.BorderBase
    val gridColor = Obsidian.BorderDim
    val curveColor = if (enabled) Obsidian.Accent else Obsidian.TextMuted
    val bands20 = (bands + List(20) { 0f }).take(20)

    Canvas(
        modifier = modifier
            .clip(RoundedCornerShape(6.dp))
            .background(bgColor)
            .border(1.dp, borderColor, RoundedCornerShape(6.dp)),
    ) {
        val w = size.width
        val h = size.height
        val pad = 10f
        val gw = (w - pad * 2).coerceAtLeast(10f)
        val gh = (h - pad * 2).coerceAtLeast(10f)

        fun dbToY(db: Float): Float {
            val clamped = db.coerceIn(-15f, 15f)
            return pad + ((15f - clamped) / 30f) * gh
        }

        drawLine(gridColor, Offset(pad, dbToY(7.5f)), Offset(w - pad, dbToY(7.5f)), strokeWidth = 1f)
        drawLine(borderColor, Offset(pad, dbToY(0f)), Offset(w - pad, dbToY(0f)), strokeWidth = 1.5f)
        drawLine(gridColor, Offset(pad, dbToY(-7.5f)), Offset(w - pad, dbToY(-7.5f)), strokeWidth = 1f)

        val path = Path()
        for (i in 0 until 20) {
            val x = pad + (i / 19f) * gw
            val y = dbToY(bands20[i] + preampDb * 0.5f)
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        drawPath(path, color = curveColor, style = Stroke(width = 3f, cap = StrokeCap.Round))
        for (i in 0 until 20) {
            val x = pad + (i / 19f) * gw
            val y = dbToY(bands20[i] + preampDb * 0.5f)
            drawCircle(curveColor, radius = 3.5f, center = Offset(x, y))
        }
    }
}

@Composable
private fun EqBandVerticalSlider(
    label: String,
    db: Float,
    onDbChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    var trackHeightPx by remember { mutableIntStateOf(1) }
    val activeColor = Obsidian.Accent
    val trackColor = Obsidian.BorderBase

    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            text = "%+.0f".format(db),
            fontFamily = JetBrainsMono,
            fontSize = 9.sp,
            color = if (kotlin.math.abs(db) > 0.2f) Obsidian.TextBright else Obsidian.TextMuted,
        )
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .onSizeChanged { trackHeightPx = it.height.coerceAtLeast(1) }
                .pointerInput(Unit) {
                    detectTapGestures(
                        onDoubleTap = { onDbChange(0f) },
                        onTap = { off ->
                            val frac = 1f - (off.y / trackHeightPx.toFloat()).coerceIn(0f, 1f)
                            onDbChange(frac * 30f - 15f)
                        },
                    )
                }
                .pointerInput(Unit) {
                    detectVerticalDragGestures { change, _ ->
                        change.consume()
                        val frac = 1f - (change.position.y / trackHeightPx.toFloat()).coerceIn(0f, 1f)
                        onDbChange(frac * 30f - 15f)
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val cx = size.width / 2f
                val norm = ((db + 15f) / 30f).coerceIn(0f, 1f)
                val thumbY = size.height * (1f - norm)
                val zeroY = size.height * 0.5f
                drawLine(trackColor, Offset(cx, 6f), Offset(cx, size.height - 6f), strokeWidth = 4f, cap = StrokeCap.Round)
                drawLine(activeColor, Offset(cx, zeroY), Offset(cx, thumbY), strokeWidth = 4f, cap = StrokeCap.Round)
                drawCircle(activeColor, radius = 7f, center = Offset(cx, thumbY))
            }
        }
        Text(
            text = label,
            fontFamily = JetBrainsMono,
            fontSize = 9.sp,
            color = Obsidian.TextSecondary,
            maxLines = 1,
        )
    }
}

@Composable
private fun FxSliderRow(
    title: String,
    valueText: String,
    fraction: Float,
    onChange: (Float) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(title, fontFamily = JetBrainsMono, fontSize = 11.sp, color = Obsidian.TextSecondary)
            Text(valueText, fontFamily = JetBrainsMono, fontSize = 11.sp, color = Obsidian.TextBright)
        }
        ObsidianLinearSlider(
            valueFraction = fraction.coerceIn(0f, 1f),
            onValueChange = onChange,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
fun ThemePickerDialog(
    currentThemeId: String,
    onSelectTheme: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(10.dp),
            color = Obsidian.BgSurface,
            border = BorderStroke(1.dp, Obsidian.BorderBase),
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text("THEME", fontFamily = JetBrainsMono, fontWeight = FontWeight.Bold, fontSize = 13.sp, color = Obsidian.TextBright)
                    IconButton(onClick = onDismiss, modifier = Modifier.size(26.dp)) {
                        Icon(Icons.Rounded.Close, null, tint = Obsidian.TextSecondary, modifier = Modifier.size(16.dp))
                    }
                }
                ElioThemes.all.forEach { pal ->
                    val active = pal.id == currentThemeId
                    Surface(
                        onClick = { onSelectTheme(pal.id); onDismiss() },
                        shape = RoundedCornerShape(6.dp),
                        color = if (active) Obsidian.ItemActiveBg else Obsidian.BgCard,
                        border = BorderStroke(1.dp, if (active) Obsidian.BorderBright else Obsidian.BorderDim),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(16.dp)
                                    .clip(CircleShape)
                                    .background(pal.bgSurface)
                                    .border(2.dp, pal.accent, CircleShape),
                            )
                            Text(
                                text = pal.name,
                                fontFamily = JetBrainsMono,
                                fontSize = 12.sp,
                                fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                                color = Obsidian.TextBright,
                                modifier = Modifier.weight(1f),
                            )
                            if (active) {
                                Text("ACTIVE", fontFamily = JetBrainsMono, fontSize = 10.sp, color = Obsidian.Accent)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun QueueDialog(
    state: MiniAimpUiState,
    onJump: (Int) -> Unit,
    onRemove: (Int) -> Unit,
    onClear: () -> Unit,
    onDismiss: () -> Unit,
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier.fillMaxWidth(0.92f).fillMaxHeight(0.75f),
            shape = RoundedCornerShape(10.dp),
            color = Obsidian.BgSurface,
            border = BorderStroke(1.dp, Obsidian.BorderBase),
        ) {
            Column(modifier = Modifier.fillMaxSize().padding(12.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = "QUEUE (${state.queueTracks.size})",
                        fontFamily = JetBrainsMono,
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp,
                        color = Obsidian.TextBright,
                    )
                    Spacer(Modifier.weight(1f))
                    ObsidianTextChip(label = "Clear", onClick = onClear)
                    IconButton(onClick = onDismiss, modifier = Modifier.size(26.dp)) {
                        Icon(Icons.Rounded.Close, null, tint = Obsidian.TextSecondary, modifier = Modifier.size(16.dp))
                    }
                }
                Spacer(Modifier.height(8.dp))
                if (state.queueTracks.isEmpty()) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text("Queue is empty", fontFamily = JetBrainsMono, fontSize = 12.sp, color = Obsidian.TextMuted)
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                        contentPadding = PaddingValues(vertical = 4.dp),
                    ) {
                        itemsIndexed(state.queueTracks) { idx, t ->
                            val isCur = idx == state.currentQueueIndex
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(if (isCur) Obsidian.ItemActiveBg else Obsidian.BgCard)
                                    .clickable { onJump(idx) }
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                if (isCur) {
                                    Icon(Icons.Rounded.PlayArrow, null, tint = Obsidian.Accent, modifier = Modifier.size(14.dp))
                                } else {
                                    Text("${idx + 1}", fontFamily = JetBrainsMono, fontSize = 10.sp, color = Obsidian.TextMuted)
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(t.title, fontFamily = JetBrainsMono, fontSize = 12.sp, color = Obsidian.TextBright, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(t.artist, fontFamily = JetBrainsMono, fontSize = 10.sp, color = Obsidian.TextMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                IconButton(onClick = { onRemove(idx) }, modifier = Modifier.size(24.dp)) {
                                    Icon(Icons.Rounded.Delete, null, tint = Obsidian.TextMuted, modifier = Modifier.size(15.dp))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

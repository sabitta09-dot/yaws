/*
 * YAWS player chips: Colour Boost, HDR and AI language (dubbing).
 *
 * This file is part of YAWS, a fork of Flow (https://github.com/Flow-Tube/Flow), GPL-3.0.
 */
package io.github.aedev.flow.ui.yaws

import android.widget.Toast
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import kotlin.math.roundToInt
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.Translate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.aedev.flow.player.yaws.YawsDubbing
import io.github.aedev.flow.player.yaws.YawsVideoFx

/**
 * The chips that sit before the quality chip in the player's bottom-right corner.
 * [roomy] (fullscreen) spells "Colour Boost" out; the portrait player uses a shorter label.
 */
@Composable
fun YawsPlayerChips(
    height: Dp,
    roomy: Boolean,
) {
    val context = LocalContext.current
    LaunchedEffect(Unit) {
        io.github.aedev.flow.player.yaws.YawsSafe.appContext = context.applicationContext
        io.github.aedev.flow.player.yaws.YawsSafe.run("YAWS") {
            YawsVideoFx.load(context)
            YawsDubbing.load(context)
        }
    }
    val boost by YawsVideoFx.colourBoost.collectAsStateWithLifecycle()
    val hdr by YawsVideoFx.hdr.collectAsStateWithLifecycle()
    val dubbing by YawsDubbing.active.collectAsStateWithLifecycle()
    val dubLanguage by YawsDubbing.language.collectAsStateWithLifecycle()
    val status by YawsDubbing.status.collectAsStateWithLifecycle()
    var showDubDialog by remember { mutableStateOf(false) }
    var showBoostSlider by remember { mutableStateOf(false) }

    LaunchedEffect(status) {
        val message = status ?: return@LaunchedEffect
        if (message.startsWith("No captions") || message.startsWith("Your phone") || message.startsWith("Start a video") ||
            message.startsWith("Pro voice")
        ) {
            Toast.makeText(context, message, Toast.LENGTH_LONG).show()
        }
    }

    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        Box {
            GlassChip(
                label = if (roomy) "Colour Boost" else "",
                selected = boost,
                onVideo = true,
                height = height,
                leading =
                    if (roomy) {
                        null
                    } else {
                        { Icon(Icons.Outlined.Palette, contentDescription = "Colour Boost", modifier = Modifier.size(16.dp), tint = Color.White) }
                    },
                onClick = {
                    io.github.aedev.flow.player.yaws.YawsSafe.run("Colour Boost") { YawsVideoFx.setColourBoost(context, !boost) }?.let { Toast.makeText(context, it, Toast.LENGTH_SHORT).show() }
                },
                // YAWS v2: long-press for the intensity slider (turns Colour Boost on if it was off).
                onLongClick = {
                    if (!boost) {
                        io.github.aedev.flow.player.yaws.YawsSafe.run("Colour Boost") { YawsVideoFx.setColourBoost(context, true) }?.let { Toast.makeText(context, it, Toast.LENGTH_SHORT).show() }
                    }
                    showBoostSlider = true
                },
            )
            if (showBoostSlider) {
                val density = LocalDensity.current
                Popup(
                    alignment = Alignment.BottomCenter,
                    offset = IntOffset(0, with(density) { -(height + 10.dp).roundToPx() }),
                    onDismissRequest = {
                        showBoostSlider = false
                        YawsVideoFx.setBoostLevel(context, YawsVideoFx.boostLevel.value, persist = true)
                    },
                    properties = PopupProperties(focusable = true),
                ) {
                    YawsBoostSlider()
                }
            }
        }
        GlassChip(
            label = "HDR",
            selected = hdr,
            onVideo = true,
            height = height,
            onClick = {
                io.github.aedev.flow.player.yaws.YawsSafe.run("HDR") { YawsVideoFx.setHdr(context, !hdr) }?.let { Toast.makeText(context, it, Toast.LENGTH_SHORT).show() }
            },
        )
        GlassChip(
            label = if (dubbing) dubLanguage.uppercase() else if (roomy) "AI Dub" else "",
            selected = dubbing,
            onVideo = true,
            height = height,
            leading = { Icon(Icons.Outlined.Translate, contentDescription = "AI language", modifier = Modifier.size(15.dp), tint = Color.White) },
            onClick = { showDubDialog = true },
        )
    }

    if (showDubDialog) {
        YawsDubDialog(onDismiss = { showDubDialog = false })
    }
}

/** The small liquid-glass popup that sets Colour Boost intensity live (0-100 %). */
@Composable
private fun YawsBoostSlider() {
    val context = LocalContext.current
    val saved by YawsVideoFx.boostLevel.collectAsStateWithLifecycle()
    val boost by YawsVideoFx.colourBoost.collectAsStateWithLifecycle()
    var level by remember { mutableFloatStateOf(saved) }
    Column(
        modifier =
            Modifier
                .width(248.dp)
                .liquidGlass(RoundedCornerShape(22.dp), onVideo = true)
                .padding(horizontal = 16.dp, vertical = 10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.Palette, contentDescription = null, modifier = Modifier.size(16.dp), tint = Color.White)
            Spacer(Modifier.size(6.dp))
            Text("Colour Boost", color = Color.White, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
            Spacer(Modifier.weight(1f))
            Text("${(level * 100).roundToInt()}%", color = Color.White, style = MaterialTheme.typography.labelLarge)
        }
        Slider(
            value = level,
            onValueChange = {
                level = it
                io.github.aedev.flow.player.yaws.YawsSafe.run("Colour Boost") { YawsVideoFx.setBoostLevel(context, it) }
            },
            onValueChangeFinished = { io.github.aedev.flow.player.yaws.YawsSafe.run("Colour Boost") { YawsVideoFx.setBoostLevel(context, level, persist = true) } },
            valueRange = 0f..1f,
            colors =
                SliderDefaults.colors(
                    thumbColor = Color.White,
                    activeTrackColor = MaterialTheme.colorScheme.primary,
                    inactiveTrackColor = Color.White.copy(alpha = 0.28f),
                ),
        )
        if (!boost) {
            Text("Tap the chip to turn Colour Boost on", color = Color.White.copy(alpha = 0.75f), style = MaterialTheme.typography.bodySmall)
        }
    }
}

/** Pick the language to dub into, stop dubbing, and the optional Pro voice settings. */
@Composable
fun YawsDubDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val active by YawsDubbing.active.collectAsStateWithLifecycle()
    val current by YawsDubbing.language.collectAsStateWithLifecycle()
    val status by YawsDubbing.status.collectAsStateWithLifecycle()
    var selected by remember { mutableStateOf(current) }
    var showPro by remember { mutableStateOf(false) }
    var proEnabled by remember { mutableStateOf(YawsDubbing.proEnabled(context)) }
    var proKey by remember { mutableStateOf(YawsDubbing.proKey(context)) }
    var proVoice by remember { mutableStateOf(YawsDubbing.proVoice(context)) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.92f),
        shape = RoundedCornerShape(32.dp),
        icon = { Icon(Icons.Outlined.Translate, contentDescription = null) },
        title = { Text("AI language") },
        text = {
            Column {
                Text(
                    "Hear this video in another language. YAWS translates the captions and reads them with your " +
                        "phone's most natural voice, keeping the original music quietly underneath. Free; works on videos with captions.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (status != null) {
                    Spacer(Modifier.size(8.dp))
                    Text(status.orEmpty(), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                }
                Spacer(Modifier.size(8.dp))
                LazyColumn(modifier = Modifier.heightIn(max = 260.dp)) {
                    items(YawsDubbing.LANGUAGES, key = { it.code }) { lang ->
                        Row(
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .clickable { selected = lang.code }
                                    .padding(vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = selected == lang.code, onClick = { selected = lang.code })
                            Text(lang.name, style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                }
                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth().clickable { showPro = !showPro },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Pro voice (optional)", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                        Text(
                            "Use your own ElevenLabs API key for studio-quality voices",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(checked = proEnabled, onCheckedChange = {
                        proEnabled = it
                        showPro = it || showPro
                    })
                }
                if (showPro) {
                    Spacer(Modifier.size(6.dp))
                    OutlinedTextField(
                        value = proKey,
                        onValueChange = { proKey = it },
                        label = { Text("ElevenLabs API key") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.size(6.dp))
                    OutlinedTextField(
                        value = proVoice,
                        onValueChange = { proVoice = it },
                        label = { Text("Voice ID") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                YawsDubbing.saveProSettings(context, proEnabled, proKey, proVoice)
                io.github.aedev.flow.player.yaws.YawsSafe.run("AI Dub") { YawsDubbing.start(context, selected) }
                onDismiss()
            }) { Text(if (active) "Switch language" else "Dub video") }
        },
        dismissButton = {
            if (active) {
                TextButton(onClick = {
                    io.github.aedev.flow.player.yaws.YawsSafe.run("AI Dub") { YawsDubbing.stop() }
                    onDismiss()
                }) { Text("Stop dubbing") }
            } else {
                TextButton(onClick = {
                    YawsDubbing.saveProSettings(context, proEnabled, proKey, proVoice)
                    onDismiss()
                }) { Text("Close") }
            }
        },
    )
}

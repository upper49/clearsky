package com.freebuff.clearsky

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

private val InkBlue = Color(0xFF0E4F78)
private val PrimaryBlue = Color(0xFF1B87C9)
private val ScreenBg = Color(0xFFEDF7FF)
private val CardBg = Color(0xFFFFFFFF)

@Composable
fun ClearSkyTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = lightColorScheme(
            primary = PrimaryBlue,
            onPrimary = Color.White,
            surface = CardBg,
            background = ScreenBg,
            onSurface = InkBlue,
            onBackground = InkBlue,
            surfaceVariant = Color(0xFFDCEFFA),
            onSurfaceVariant = InkBlue
        ),
        content = content
    )
}

@Composable
fun AppScreen(
    overlayOk: Boolean,
    accessOk: Boolean,
    onStart: () -> Unit,
    onStop: () -> Unit,
    onOpenOverlay: () -> Unit,
    onOpenAccessibility: () -> Unit
) {
    val running by AppState.running.collectAsState()
    val status by AppState.status.collectAsState()
    val motion by AppState.motion.collectAsState()
    val frames by AppState.frames.collectAsState()
    val templates by AppState.templates.collectAsState()
    val logs by AppState.logs.collectAsState()
    val alpha by AppState.overlayAlpha.collectAsState()
    val threshold by AppState.threshold.collectAsState()
    val builtins by AppState.builtins.collectAsState()
    val timeFmt = remember { SimpleDateFormat("HH:mm:ss", Locale.getDefault()) }
    val ctx = androidx.compose.ui.platform.LocalContext.current

    Surface(Modifier.fillMaxSize(), color = ScreenBg) {
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .systemBarsPadding()
                .padding(horizontal = 18.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Header
            Column {
                Text("ClearSky", fontSize = 32.sp, fontWeight = FontWeight.ExtraBold, color = InkBlue)
                Text(
                    "A light blue overlay for the whole screen. It watches for ad exit buttons and taps them for you.",
                    color = InkBlue.copy(alpha = 0.8f), fontSize = 14.sp, lineHeight = 19.sp
                )
            }

            // Status
            SectionCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier
                            .size(13.dp)
                            .clip(CircleShape)
                            .background(if (running) Color(0xFF23A55A) else Color(0xFFB0BEC5))
                    )
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            if (running) "Protection is on" else "Protection is off",
                            fontWeight = FontWeight.Bold, fontSize = 17.sp
                        )
                        Text(if (running) status else "Idle", fontSize = 13.sp, color = InkBlue.copy(alpha = 0.75f))
                    }
                }
                if (running) {
                    Text(
                        "Frames watched: $frames · Screen motion: ${(motion * 100).toInt()}%",
                        fontSize = 12.sp, color = InkBlue.copy(alpha = 0.6f)
                    )
                }
                Button(
                    onClick = { if (running) onStop() else onStart() },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(54.dp),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Text(
                        if (running) "Stop protection" else "Start protection",
                        fontSize = 17.sp, fontWeight = FontWeight.Bold
                    )
                }
            }

            // Permissions
            SectionCard {
                Text("Permissions", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                PermRow("Display over other apps", overlayOk, "Allow", onOpenOverlay)
                PermRow("Auto-tap (accessibility service)", accessOk, "Open", onOpenAccessibility)
            }

            // Overlay and detection settings
            SectionCard {
                Text("Overlay and detection", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                Text("Light blue strength: ${(alpha * 100).roundToInt()}%", fontSize = 14.sp, fontWeight = FontWeight.Medium)
                Slider(
                    value = alpha,
                    onValueChange = { AppState.setAlpha(ctx, it) },
                    valueRange = 0.05f..0.5f
                )
                Text("Click confidence needed: ${(threshold * 100).roundToInt()}%", fontSize = 14.sp, fontWeight = FontWeight.Medium)
                Text(
                    "Higher means fewer wrong taps. Lower means more taps.",
                    fontSize = 12.sp, color = InkBlue.copy(alpha = 0.65f)
                )
                Slider(
                    value = threshold,
                    onValueChange = { AppState.setThreshold(ctx, it) },
                    valueRange = 0.60f..0.92f
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Find common exit buttons (X, Skip, Close)", fontSize = 14.sp, fontWeight = FontWeight.Medium)
                        Text("Works without training.", fontSize = 12.sp, color = InkBlue.copy(alpha = 0.65f))
                    }
                    Switch(
                        checked = builtins,
                        onCheckedChange = { AppState.setBuiltins(ctx, it) }
                    )
                }
                OutlinedButton(
                    onClick = {
                        AppState.resetToDefault(ctx)
                        AppState.log("Settings reset to default. Learned exit icons are kept.")
                    },
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text("Reset to default")
                }
                Text(
                    "Puts overlay strength, confidence, built-in search and button position back to default. Learned exit icons are kept.",
                    fontSize = 12.sp, color = InkBlue.copy(alpha = 0.65f)
                )
            }

            // Training
            SectionCard {
                Text("Train the AI", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                Text(
                    "1. Start protection.\n2. When an ad shows its exit icon, tap the small floating button on the screen.\n3. Tap the exit icon on the ad. ClearSky saves that spot (its x and y position) and keeps all learned icons.",
                    fontSize = 14.sp, lineHeight = 20.sp
                )
                if (templates.isEmpty()) {
                    Text(
                        "No learned exit icons yet. The AI also looks for common X, Skip and Close buttons on its own.",
                        fontSize = 13.sp, color = InkBlue.copy(alpha = 0.65f)
                    )
                } else {
                    Row(
                        Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        templates.forEachIndexed { index, t ->
                            Column(
                                Modifier.width(92.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                val bmp = t.preview
                                if (bmp != null) {
                                    Image(
                                        bitmap = bmp.asImageBitmap(),
                                        contentDescription = "Learned exit icon ${index + 1}",
                                        modifier = Modifier
                                            .size(64.dp)
                                            .clip(RoundedCornerShape(12.dp))
                                            .background(Color(0xFF102030))
                                    )
                                }
                                Text("${t.label} ${index + 1}", fontSize = 11.sp, maxLines = 1)
                                TextButton(
                                    onClick = { AppState.removeTemplate(t.id) },
                                    contentPadding = PaddingValues(0.dp)
                                ) {
                                    Text("Remove", fontSize = 12.sp)
                                }
                            }
                        }
                    }
                    OutlinedButton(
                        onClick = { AppState.clearTemplates() },
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text("Forget all learned icons")
                    }
                }
            }

            // Activity log
            SectionCard {
                Text("Activity", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                if (logs.isEmpty()) {
                    Text("Nothing yet.", fontSize = 13.sp, color = InkBlue.copy(alpha = 0.65f))
                } else {
                    logs.take(14).forEach { e ->
                        Row {
                            Text(timeFmt.format(Date(e.time)), fontSize = 12.sp, color = InkBlue.copy(alpha = 0.55f))
                            Spacer(Modifier.width(8.dp))
                            Text(e.text, fontSize = 12.sp, lineHeight = 17.sp)
                        }
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}

@Composable
private fun SectionCard(content: @Composable () -> Unit) {
    Card(
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = CardBg),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            content()
        }
    }
}

@Composable
private fun PermRow(label: String, ok: Boolean, action: String, onClick: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(label, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            Text(
                if (ok) "Ready" else "Needs permission",
                fontSize = 12.sp,
                color = if (ok) Color(0xFF1E8E4E) else Color(0xFFC0392B)
            )
        }
        TextButton(onClick = onClick) { Text(action) }
    }
}


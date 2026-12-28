package com.phoneuse.ui.voice

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.phoneuse.app.AppGraph
import com.phoneuse.i18n.tr
import com.phoneuse.team.TeamConfig
import com.phoneuse.ui.theme.pu
import com.phoneuse.voice.JarvisBubble
import com.phoneuse.voice.JarvisController
import com.phoneuse.voice.JarvisLines
import com.phoneuse.voice.JarvisPhase

/**
 * Jarvis orb row above the composer: tap to talk in Arabic, tap again to stop. The ring follows the
 * phase (gold idle, arc-reactor cyan listening/speaking, armor red thinking/working — matching the
 * Iron Man theme and the floating bubble). Shown only when the Jarvis toggle is on; wake listening
 * and the floating bubble follow their own explicit toggles and stop when this leaves composition,
 * except the bubble itself, which is meant to stay over other apps until dismissed.
 */
@Composable
fun JarvisOrbRow(
    onCommand: (String) -> Boolean,
    running: Boolean,
    stepLines: List<String>,
    lastReply: String?,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val config by AppGraph.settings.teamConfig.collectAsState(TeamConfig())
    if (!config.jarvisVoice) return

    val jarvis = remember(context) { JarvisController(context.applicationContext, onCommand) }
    val state by jarvis.state.collectAsState()

    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) jarvis.tapOrb()
    }
    fun tap() {
        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        if (granted || state.phase != JarvisPhase.IDLE) jarvis.tapOrb()
        else permission.launch(Manifest.permission.RECORD_AUDIO)
    }

    // Wake listening only while this screen is visible and its toggle is on.
    LaunchedEffect(config.jarvisWake) { jarvis.setWakeArmed(config.jarvisWake) }
    // Floating bubble follows its toggle; dismissing it by hand hides it until toggled again.
    LaunchedEffect(config.jarvisBubble) {
        if (config.jarvisBubble) JarvisBubble.show(context, jarvis) else JarvisBubble.hide()
    }
    // Spoken progress from executor steps, and the reply when the run ends.
    LaunchedEffect(stepLines.size) { stepLines.lastOrNull()?.let { jarvis.onStepLine(it) } }
    LaunchedEffect(running) {
        if (!running) {
            val reply = lastReply?.takeIf { it.isNotBlank() }
            if (reply != null) jarvis.onReply(reply) else jarvis.onRunEndedWithoutReply()
        }
    }
    DisposableEffect(jarvis) {
        onDispose {
            jarvis.setWakeArmed(false)
            jarvis.destroy()
        }
    }

    val pulse = rememberInfiniteTransition(label = "jarvis")
    val glow by pulse.animateFloat(
        initialValue = 0.35f, targetValue = 0.9f,
        animationSpec = infiniteRepeatable(tween(900), RepeatMode.Reverse), label = "glow",
    )
    val ring = when (state.phase) {
        JarvisPhase.IDLE -> Color(0xFFE8B84B)
        JarvisPhase.LISTENING, JarvisPhase.SPEAKING -> Color(0xFF7FE7F2)
        JarvisPhase.THINKING, JarvisPhase.WORKING -> Color(0xFFFF5A4E)
        JarvisPhase.ERROR -> pu.danger
    }
    Row(
        modifier.fillMaxWidth().padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Canvas(
            Modifier.size(56.dp)
                .semantics { contentDescription = tr("Talk to Jarvis", "자비스에게 말하기") }
                .clickable { tap() },
        ) {
            val r = size.minDimension / 2f
            drawCircle(Color(0xFF8E161C), radius = r * 0.92f)
            drawCircle(ring.copy(alpha = if (state.active) glow else 0.85f), radius = r * 0.92f, style = Stroke(3.dp.toPx()))
            drawCircle(Color(0xFFBFF3FA), radius = r * 0.24f, center = Offset(center.x, center.y - r * 0.25f))
        }
        Column(Modifier.weight(1f)) {
            Text("جارفيس", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = pu.text)
            Text(
                state.heard.ifBlank { state.status.ifBlank { JarvisLines.LISTENING } },
                fontSize = 13.sp, color = pu.textSub, maxLines = 2,
            )
        }
        if (state.active) {
            Text(
                tr("Stop Jarvis", "자비스 멈추기"),
                fontSize = 13.sp, fontWeight = FontWeight.Bold, color = pu.danger,
                modifier = Modifier.clickable { jarvis.stop() }.padding(8.dp),
            )
        }
    }
}

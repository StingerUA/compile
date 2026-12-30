package com.stingerua.rttranslator.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.stingerua.rttranslator.R

private val IdleBlue = Color(0xFF1E6BFF)
private val RecordingRed = Color(0xFFFF1F2D)

@Composable
fun RecordButton(recording: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val color by animateColorAsState(if (recording) RecordingRed else IdleBlue, label = "button")
    Box(Modifier.size(220.dp), contentAlignment = Alignment.Center) {
        if (recording) Pulse()
        Box(
            Modifier
                .size(124.dp)
                .alpha(if (enabled || recording) 1f else 0.35f)
                .clip(CircleShape)
                .background(color)
                .clickable(enabled = enabled || recording, role = Role.Button, onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painterResource(if (recording) R.drawable.ic_pause else R.drawable.ic_play),
                contentDescription = stringResource(
                    if (recording) R.string.stop_recording else R.string.start_recording
                ),
                tint = Color.White,
                modifier = Modifier.size(68.dp),
            )
        }
    }
}

/** Две красные волны, расходящиеся от края кнопки. */
@Composable
private fun Pulse() {
    val progress by rememberInfiniteTransition(label = "pulse").animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1800, easing = LinearEasing), RepeatMode.Restart),
        label = "pulse",
    )
    Canvas(Modifier.fillMaxSize()) {
        val from = 62.dp.toPx()
        val to = size.minDimension / 2
        for (offset in listOf(0f, 0.5f)) {
            val p = (progress + offset) % 1f
            drawCircle(RecordingRed, radius = from + (to - from) * p, alpha = 0.45f * (1 - p))
        }
    }
}

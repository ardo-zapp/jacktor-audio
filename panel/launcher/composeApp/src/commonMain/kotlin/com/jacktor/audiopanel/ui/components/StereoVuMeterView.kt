package com.jacktor.audiopanel.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jacktor.audiopanel.ui.theme.IndustrialError
import com.jacktor.audiopanel.ui.theme.IndustrialPrimary
import com.jacktor.audiopanel.ui.theme.IndustrialSecondary
import com.jacktor.audiopanel.ui.theme.IndustrialSurface
import com.jacktor.audiopanel.ui.theme.IndustrialTertiary
import com.jacktor.audiopanel.ui.theme.JetBrainsMono

@Composable
fun StereoVuMeterView(
    vuL: Int,
    vuR: Int,
    clipping: Boolean,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .background(IndustrialSurface, RoundedCornerShape(8.dp))
            .border(1.dp, Color(0xFF333D4B), RoundedCornerShape(8.dp))
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("STEREO VU METER", color = IndustrialPrimary, fontFamily = JetBrainsMono, fontWeight = FontWeight.Bold, fontSize = 11.sp)
            if (clipping) {
                Text("CLIP", color = IndustrialError, fontFamily = JetBrainsMono, fontWeight = FontWeight.Bold, fontSize = 10.sp)
            }
        }
        VuBarRow("L", vuL)
        VuBarRow("R", vuR)
    }
}

@Composable
private fun VuBarRow(channel: String, level: Int) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Text(channel, color = IndustrialSecondary, fontFamily = JetBrainsMono, fontWeight = FontWeight.Bold, fontSize = 11.sp, modifier = Modifier.width(16.dp))
        Canvas(modifier = Modifier.weight(1f).height(12.dp)) {
            val segs = 28
            val gap = 2.dp.toPx()
            val segW = (size.width - gap * (segs - 1)) / segs
            val activeSegs = ((level.coerceIn(0, 255) / 255f) * segs).toInt()
            for (i in 0 until segs) {
                val ratio = i.toFloat() / segs
                val color = if (i < activeSegs) {
                    when {
                        ratio > 0.85f -> IndustrialError
                        ratio > 0.65f -> IndustrialSecondary
                        else -> IndustrialTertiary
                    }
                } else {
                    Color(0xFF1F2630)
                }
                drawRoundRect(
                    color = color,
                    topLeft = Offset(i * (segW + gap), 0f),
                    size = Size(segW, size.height),
                    cornerRadius = CornerRadius(2f, 2f)
                )
            }
        }
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = level.coerceIn(0, 255).toString().padStart(3, '0'),
            color = Color(0xFF9CA3AF),
            fontFamily = JetBrainsMono,
            fontSize = 10.sp
        )
    }
}

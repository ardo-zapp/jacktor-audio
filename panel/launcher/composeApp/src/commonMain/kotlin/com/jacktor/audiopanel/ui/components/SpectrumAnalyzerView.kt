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
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jacktor.audiopanel.ui.theme.IndustrialError
import com.jacktor.audiopanel.ui.theme.IndustrialPrimary
import com.jacktor.audiopanel.ui.theme.IndustrialSecondary
import com.jacktor.audiopanel.ui.theme.IndustrialSurface
import com.jacktor.audiopanel.ui.theme.IndustrialTertiary
import com.jacktor.audiopanel.ui.theme.JetBrainsMono

@Composable
fun SpectrumAnalyzerView(
    bands: IntArray,
    mode: String = "fft",
    boxHeight: Dp = 150.dp,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .background(IndustrialSurface, RoundedCornerShape(8.dp))
            .border(1.dp, Color(0xFF333D4B), RoundedCornerShape(8.dp))
            .padding(horizontal = 10.dp, vertical = 6.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "AUDIO SPECTRUM ANALYZER (${bands.size} BANDS)",
                color = IndustrialPrimary,
                fontFamily = JetBrainsMono,
                fontWeight = FontWeight.Bold,
                fontSize = 11.sp
            )
            Text(
                text = mode.uppercase(),
                color = IndustrialSecondary,
                fontFamily = JetBrainsMono,
                fontWeight = FontWeight.Bold,
                fontSize = 10.sp
            )
        }
        Spacer(modifier = Modifier.height(6.dp))
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(boxHeight)
                .background(Color(0xFF0B0E13), RoundedCornerShape(5.dp))
                .border(1.dp, Color(0xFF1F2630), RoundedCornerShape(5.dp))
        ) {
            val count = bands.size.coerceAtLeast(1)
            val gap = 2.dp.toPx()
            val pad = 4.dp.toPx()
            val usableW = size.width - pad * 2f
            val usableH = size.height - pad * 2f
            val barW = ((usableW - gap * (count - 1)) / count).coerceAtLeast(2f)

            for (i in 0 until count) {
                val ratio = (bands[i].coerceIn(0, 255) / 255f)
                val barH = (usableH * ratio).coerceAtLeast(if (ratio > 0f) 2f else 1f)
                val x = pad + i * (barW + gap)
                val y = pad + (usableH - barH)
                val color = when {
                    ratio > 0.85f -> IndustrialError
                    ratio > 0.65f -> IndustrialSecondary
                    else -> IndustrialTertiary
                }
                drawRoundRect(
                    color = color,
                    topLeft = Offset(x, y),
                    size = Size(barW, barH),
                    cornerRadius = CornerRadius(2f, 2f)
                )
            }
        }
    }
}

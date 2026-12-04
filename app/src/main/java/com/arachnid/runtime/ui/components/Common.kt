package com.arachnid.runtime.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.arachnid.runtime.ui.theme.ArachnidCyan
import com.arachnid.runtime.ui.theme.ArachnidError
import com.arachnid.runtime.ui.theme.ArachnidOutline
import com.arachnid.runtime.ui.theme.ArachnidSuccess
import com.arachnid.runtime.ui.theme.ArachnidSurface
import com.arachnid.runtime.ui.theme.ArachnidSurfaceHigh
import com.arachnid.runtime.ui.theme.ArachnidTextMuted
import com.arachnid.runtime.ui.theme.ArachnidViolet
import com.arachnid.runtime.ui.theme.ArachnidWarning

enum class Tone { NEUTRAL, ACCENT, SUCCESS, WARNING, ERROR, INFO }

@Composable
fun SectionCard(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    content: @Composable () -> Unit,
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = ArachnidSurface),
        border = androidx.compose.foundation.BorderStroke(1.dp, ArachnidOutline),
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
            if (subtitle != null) {
                Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = ArachnidTextMuted)
            }
            content()
        }
    }
}

@Composable
fun KeyValueRow(label: String, value: String, mono: Boolean = false, tone: Tone = Tone.NEUTRAL) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = ArachnidTextMuted,
            modifier = Modifier.width(140.dp),
        )
        Text(
            text = value.ifBlank { "—" },
            style = if (mono) {
                MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace)
            } else {
                MaterialTheme.typography.bodyMedium
            },
            color = toneColor(tone),
            modifier = Modifier.weight(1f),
            textAlign = androidx.compose.ui.text.style.TextAlign.End,
        )
    }
}

@Composable
fun StatusChip(text: String, tone: Tone = Tone.NEUTRAL) {
    val color = toneColor(tone)
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(color.copy(alpha = 0.14f))
            .border(1.dp, color.copy(alpha = 0.5f), RoundedCornerShape(50))
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
            color = color,
        )
    }
}

@Composable
fun MetricTile(label: String, value: String, caption: String = "", modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .background(ArachnidSurfaceHigh)
            .border(1.dp, ArachnidOutline, RoundedCornerShape(16.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(label.uppercase(), style = MaterialTheme.typography.labelSmall, color = ArachnidTextMuted)
        Text(value, style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurface)
        if (caption.isNotBlank()) {
            Text(caption, style = MaterialTheme.typography.labelSmall, color = ArachnidTextMuted)
        }
    }
}

@Composable
fun EmptyState(title: String, body: String) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(ArachnidSurface)
            .border(1.dp, ArachnidOutline, RoundedCornerShape(18.dp))
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        Text(body, style = MaterialTheme.typography.bodyMedium, color = ArachnidTextMuted)
    }
}

@Composable
fun BulletDot(tone: Tone = Tone.NEUTRAL) {
    Spacer(
        modifier = Modifier
            .size(6.dp)
            .clip(RoundedCornerShape(50))
            .background(toneColor(tone)),
    )
}

@Composable
fun toneColor(tone: Tone): Color = when (tone) {
    Tone.NEUTRAL -> ArachnidTextMuted
    Tone.ACCENT -> ArachnidViolet
    Tone.SUCCESS -> ArachnidSuccess
    Tone.WARNING -> ArachnidWarning
    Tone.ERROR -> ArachnidError
    Tone.INFO -> ArachnidCyan
}

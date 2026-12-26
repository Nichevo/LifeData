package app.lifedata.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.lifedata.data.Gap
import app.lifedata.data.PlaceEntity
import app.lifedata.data.VisitEntity
import app.lifedata.ui.Fmt
import app.lifedata.ui.Quiet
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** Short enough that one visit could account for all of it. */
val Gap.isShort: Boolean get() = span.ms <= 24 * 3_600_000L

/** Time nothing was recorded for, with the likeliest ways to fill it a tap away. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun GapRow(gap: Gap, places: List<PlaceEntity>, dayStartMs: Long, dayEndMs: Long, zone: ZoneId, onStretch: (VisitEntity) -> Unit, onElsewhere: () -> Unit) {
    fun at(ms: Long): String = Fmt.clock(ms, zone) + when {
        ms in dayStartMs..dayEndMs -> ""
        ms in (dayStartMs - 86_400_000L)..dayStartMs -> " yesterday"
        ms in dayEndMs..(dayEndMs + 86_400_000L) -> " next day"
        else -> DateTimeFormatter.ofPattern(" 'on' d MMM").format(Instant.ofEpochMilli(ms).atZone(zone))
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Canvas(Modifier.width(6.dp).height(36.dp)) {
                drawLine(Color(0xFFB5B8BC), Offset(size.width / 2, 0f), Offset(size.width / 2, size.height), size.width, pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx())))
            }
            Column(Modifier.weight(1f)) {
                Text(if (gap.paused) "Paused by you" else if (gap.removed) "Removed by you" else "Not recorded", color = Quiet, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                Text("${at(gap.span.startMs)} to ${at(gap.span.endMs)}" + if (gap.paused) ". Not counted as missed" else "", color = Quiet, fontSize = 12.5.sp)
            }
            Text(Fmt.duration(minOf(gap.span.endMs, dayEndMs) - maxOf(gap.span.startMs, dayStartMs)), color = Quiet, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            fun name(v: VisitEntity) = places.firstOrNull { it.id == v.placeId }?.name
            val before = gap.before?.let(::name); val after = gap.after?.let(::name)
            if (gap.missed && gap.isShort) {
                if (before != null && gap.before?.placeId == gap.after?.placeId) AssistChip(onClick = { onStretch(gap.before!!) }, label = { Text("At $before all along") })
                else {
                    if (before != null) AssistChip(onClick = { onStretch(gap.before!!) }, label = { Text("Still at $before") })
                    if (after != null) AssistChip(onClick = { onStretch(gap.after!!) }, label = { Text(if (after.equals("home", ignoreCase = true)) "Came home" else "Already at $after") })
                }
            }
            AssistChip(onClick = onElsewhere, label = { Text(if (!gap.missed || !gap.isShort) "Add a visit…" else "Somewhere else…") })
        }
    }
}

package app.lifedata.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.lifedata.core.HistoryBar
import app.lifedata.core.Period
import app.lifedata.core.PeriodNames
import app.lifedata.core.Rollups
import app.lifedata.core.TimeEntry
import java.time.LocalDate

fun Rollups.names(period: Period, date: LocalDate, today: LocalDate) =
    PeriodNames(period, rangeContaining(date, period), rangeContaining(today, period))

/** How many bars a history chart shows. */
fun historyCount(period: Period) = if (period == Period.YEAR) 6 else 12

/** The bars around [date]: up to now while it's recent enough to be among them, otherwise ending at it. */
fun Rollups.barsAround(mine: List<TimeEntry>, date: LocalDate, today: LocalDate, period: Period): List<HistoryBar> {
    val n = historyCount(period)
    val recent = step(today, period, -(n - 1).toLong()) <= rangeContaining(date, period).start
    return bars(mine, if (recent) today else date, period, n)
}

/** Week, Month, Year (and Day, where that's what was opened). */
@Composable
fun PeriodPicker(
    /** Null when it's [extra] that's picked. */ period: Period?,
    options: List<Period> = listOf(Period.WEEK, Period.MONTH, Period.YEAR), /** Another choice at the end. */ extra: String? = null, onExtra: () -> Unit = {}, onPick: (Period) -> Unit,
) {
    val count = options.size + if (extra != null) 1 else 0
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        options.forEachIndexed { i, p ->
            SegmentedButton(selected = period == p, onClick = { onPick(p) }, shape = SegmentedButtonDefaults.itemShape(i, count)) {
                Text(p.name.lowercase().replaceFirstChar { it.uppercase() })
            }
        }
        if (extra != null) SegmentedButton(selected = period == null, onClick = onExtra, shape = SegmentedButtonDefaults.itemShape(options.size, count), icon = {}) { Text(extra, fontSize = 13.sp, maxLines = 1) }
    }
}

/** Steps to the period before or after, with a way straight back to now. */
@Composable
fun PeriodStepper(rollups: Rollups, period: Period, date: LocalDate, today: LocalDate, earliest: LocalDate?, onDate: (LocalDate) -> Unit) {
    val names = rollups.names(period, date, today)
    Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = { onDate(rollups.step(date, period, -1)) }, enabled = earliest != null && earliest < rollups.rangeContaining(date, period).start) {
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Earlier")
        }
        Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(names.title, color = Ink, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
            Text(names.ago, color = Quiet, fontSize = 12.sp)
            if (!names.isCurrent) Text("Back to this ${period.name.lowercase()}", Modifier.clickable { onDate(today) }.padding(vertical = 6.dp, horizontal = 12.dp),
                color = Accent, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        }
        IconButton(onClick = { rollups.step(date, period, 1).let { onDate(if (it > today) today else it) } }, enabled = !names.isCurrent) {
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Later")
        }
    }
}

/** Time or visits per period, with the one being looked at picked out. Tap a bar to look at that one. */
@Composable
fun HistoryChart(
    title: String, bars: List<HistoryBar>, date: LocalDate, today: LocalDate, period: Period, rollups: Rollups, color: Color,
    /** When recording began, so that the average leaves out the time before it. */
    firstMs: Long?,
    byVisits: Boolean = false, onPick: (LocalDate) -> Unit,
) {
    if (bars.isEmpty()) return
    fun value(b: HistoryBar) = if (byVisits) b.visits.toDouble() else b.ms.toDouble()
    val average = rollups.average(bars, firstMs, System.currentTimeMillis(), ::value)
    val max = bars.maxOf(::value).coerceAtLeast(1.0)
    val picked = bars.indexOfFirst { date >= it.range.start && date < it.range.endExclusive }
    val pick by rememberUpdatedState(onPick)
    Row(Modifier.fillMaxWidth()) {
        Text(title, Modifier.weight(1f).padding(end = 8.dp), color = Ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        Text("Average " + if (byVisits) "%.1f".format(average) else Fmt.duration(average.toLong()), color = Quiet, fontSize = 12.sp)
    }
    Canvas(
        Modifier.fillMaxWidth().height(100.dp).padding(top = 8.dp).pointerInput(bars, today) {
            detectTapGestures { at ->
                val i = (at.x / size.width * bars.size).toInt().coerceIn(0, bars.lastIndex)
                pick(if (today < bars[i].range.endExclusive) today else bars[i].range.start)
            }
        },
    ) {
        val gap = 5.dp.toPx()
        val w = (size.width - gap * (bars.size - 1)) / bars.size
        bars.forEachIndexed { i, b ->
            val h = (size.height * value(b) / max).toFloat()
            drawRoundRect(
                color.copy(alpha = if (i == picked) 1f else 0.4f),
                topLeft = Offset(i * (w + gap), size.height - h), size = Size(w, h), cornerRadius = CornerRadius(4.dp.toPx()),
            )
        }
    }
    Row(Modifier.fillMaxWidth().padding(top = 4.dp)) {
        val last = rollups.names(period, bars.last().range.start, today)
        Text(rollups.names(period, bars.first().range.start, today).short, Modifier.weight(1f), color = Quiet, fontSize = 11.sp)
        Text(if (last.isCurrent) last.ago else last.short, color = Quiet, fontSize = 11.sp)
    }
}

package app.lifedata.widget

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.LinearProgressIndicator
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.updateAll
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.ContentScale
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.TextAlign
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import app.lifedata.ui.Fmt
import app.lifedata.ui.Looks
import app.lifedata.ui.MainActivity
import java.time.Instant
import java.time.ZoneId
import kotlin.math.abs

// ---- Shared look ---------------------------------------------------------------------------

// Drawn once for light or dark, whichever it is now, because the pictures in them can't change by
// themselves. LifeDataApp draws them again when it changes.
private fun tone(light: Long, dark: Long) = app.lifedata.ui.tone(light, dark)
private val White get() = ColorProvider(tone(0xFFFFFFFF, 0xFF1D1F24))
private val Ink get() = ColorProvider(tone(0xFF1A1A1A, 0xFFECEDEF))
private val Quiet get() = ColorProvider(tone(0xFF5F6368, 0xFFA3A8B0))
private val TrackColor get() = tone(0xFFEDEDEA, 0xFF33373D)
private val Track get() = ColorProvider(TrackColor)
private fun c(argb: Long) = ColorProvider(Fmt.color(argb))
private val Up get() = ColorProvider(tone(0xFF1E7B44, 0xFF74D29A))
private val Down get() = ColorProvider(tone(0xFFB3261E, 0xFFFF9B92))

private fun open(context: Context, screen: String, action: String? = null) = actionStartActivity(MainActivity.intent(context, screen, action))

@Composable
private fun Panel(context: Context, screen: String, content: @Composable () -> Unit) {
    Box(
        GlanceModifier.fillMaxSize().background(White).cornerRadius(24.dp).padding(14.dp).clickable(open(context, screen)),
    ) { content() }
}

@Composable
private fun Label(text: String) = Text(text.uppercase(), style = TextStyle(color = Quiet, fontSize = 11.sp, fontWeight = FontWeight.Medium))

@Composable
private fun Dot(color: Long) = Box(GlanceModifier.size(9.dp).background(c(color)).cornerRadius(3.dp)) {}

private fun donut(slices: List<Slice>, px: Int = 240): Bitmap {
    val bmp = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
    val cv = Canvas(bmp)
    val stroke = px * 0.13f
    val r = RectF(stroke / 2, stroke / 2, px - stroke / 2, px - stroke / 2)
    val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = stroke }
    p.color = TrackColor.toArgb(); cv.drawArc(r, 0f, 360f, false, p)
    val total = slices.sumOf { it.ms }.toFloat()
    if (total > 0) {
        var a = -90f
        slices.forEach { s ->
            val sweep = s.ms / total * 360f
            p.color = Fmt.color(s.color).toArgb(); cv.drawArc(r, a, (sweep - 1.5f).coerceAtLeast(0.5f), false, p); a += sweep
        }
    }
    return bmp
}

private fun clock(ms: Long) = Fmt.clock(ms, ZoneId.systemDefault())

/** Short durations for tight spaces: 58h, 3h40, 45m. */
private fun short(ms: Long): String {
    val mins = abs(ms) / 60_000
    val h = mins / 60
    return when { h >= 10 -> "${h}h"; h > 0 -> "${h}h%02d".format(mins % 60); else -> "${mins}m" }
}
/** Changes: +50m, +1.3h, +12h. */
private fun tinyDelta(ms: Long): String {
    val mins = abs(ms) / 60_000
    return when { mins < 60 -> "${mins}m"; mins < 600 -> "%.1fh".format(mins / 60.0); else -> "${mins / 60}h" }
}
private fun signed(ms: Long?) = if (ms == null) "–" else if (abs(ms) < 60_000) "same" else (if (ms > 0) "+" else "−") + tinyDelta(ms)
private fun deltaColor(ms: Long?) = if (ms == null || abs(ms) < 60_000) Quiet else if (ms > 0) Up else Down

/** Today as one colour strip, with a dark marker at now. */
private fun dayStrip(segs: List<DaySeg>, nowFrac: Float, w: Int = 900, h: Int = 48): Bitmap {
    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val cv = Canvas(bmp)
    val p = Paint(Paint.ANTI_ALIAS_FLAG)
    val top = 6f; val bottom = h - 6f
    p.color = TrackColor.toArgb(); cv.drawRoundRect(RectF(0f, top, w.toFloat(), bottom), 10f, 10f, p)
    segs.forEach { sg -> p.color = Fmt.color(sg.color).toArgb(); cv.drawRect(RectF(sg.from * w, top, (sg.to * w).coerceAtLeast(sg.from * w + 2), bottom), p) }
    p.color = tone(0xFF1A1A1A, 0xFFFFFFFF).toArgb(); val x = nowFrac * w
    cv.drawRoundRect(RectF((x - 3).coerceAtLeast(0f), 0f, (x + 3).coerceAtMost(w.toFloat()), h.toFloat()), 3f, 3f, p)
    return bmp
}

/** Hours out each day of the week as small bars; today is darker. */
private fun dayBars(hours: List<Float?>, todayIndex: Int, w: Int = 700, h: Int = 120): Bitmap {
    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val cv = Canvas(bmp)
    val p = Paint(Paint.ANTI_ALIAS_FLAG)
    val max = (hours.filterNotNull().maxOrNull() ?: 1f).coerceAtLeast(4f)
    val slot = w / 7f; val bw = slot * 0.62f
    for (i in 0 until 7) {
        val v = hours.getOrNull(i)
        val left = i * slot + (slot - bw) / 2
        p.color = TrackColor.toArgb(); cv.drawRoundRect(RectF(left, 0f, left + bw, h.toFloat()), 8f, 8f, p)
        if (v != null && v > 0) {
            p.color = (if (i == todayIndex) tone(0xFF3B6FD8, 0xFF9DBBFF) else tone(0xFF9DB7EC, 0xFF4F6CA6)).toArgb()
            cv.drawRoundRect(RectF(left, h - (v / max) * h, left + bw, h.toFloat()), 8f, 8f, p)
        }
    }
    return bmp
}

// ---- Widgets -------------------------------------------------------------------------------

/** Base: loads real data for the home screen, sample data for the picker preview. */
abstract class LifeWidget(private val previewSize: DpSize) : GlanceAppWidget() {
    override val sizeMode = SizeMode.Exact
    override val previewSizeMode = SizeMode.Responsive(setOf(previewSize))

    @Composable abstract fun Content(context: Context, s: WidgetSnapshot)

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val s = runCatching { WidgetSnapshot.load(context) }.getOrElse { WidgetSnapshot.empty() }
        provideContent { Content(context, s) }
    }

    override suspend fun providePreview(context: Context, widgetCategory: Int) {
        provideContent { Content(context, WidgetSnapshot.sample()) }
    }
}

class TodayWidget : LifeWidget(DpSize(250.dp, 110.dp)) {
    @Composable override fun Content(context: Context, s: WidgetSnapshot) = Panel(context, "today") {
        Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
            Image(ImageProvider(donut(s.today)), contentDescription = "Today so far", modifier = GlanceModifier.size(92.dp))
            Spacer(GlanceModifier.width(14.dp))
            Column(GlanceModifier.defaultWeight()) {
                Label("Today so far")
                Spacer(GlanceModifier.height(4.dp))
                if (s.today.isEmpty()) Text("Nothing yet", style = TextStyle(color = Quiet, fontSize = 13.sp))
                s.today.take(3).forEach { t ->
                    Row(GlanceModifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                        Dot(t.color); Spacer(GlanceModifier.width(6.dp))
                        Text(t.name, GlanceModifier.defaultWeight(), style = TextStyle(color = Ink, fontSize = 13.sp), maxLines = 1)
                        Text(Fmt.duration(t.ms), style = TextStyle(color = Ink, fontSize = 13.sp, fontWeight = FontWeight.Bold))
                    }
                }
            }
        }
    }
}

class NowWidget : LifeWidget(DpSize(110.dp, 110.dp)) {
    @Composable override fun Content(context: Context, s: WidgetSnapshot) = Panel(context, "timeline") {
        Column(GlanceModifier.fillMaxSize()) {
            Label("Now")
            Spacer(GlanceModifier.defaultWeight())
            if (s.nowPlace != null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Dot(s.nowColor); Spacer(GlanceModifier.width(6.dp))
                    Text(s.nowPlace, style = TextStyle(color = Ink, fontSize = 17.sp, fontWeight = FontWeight.Bold), maxLines = 1)
                }
                s.nowSinceMs?.let { Text("since ${clock(it)}", style = TextStyle(color = Quiet, fontSize = 12.sp)) }
                Spacer(GlanceModifier.defaultWeight())
                Text(Fmt.duration(s.nowMs), style = TextStyle(color = Ink, fontSize = 22.sp, fontWeight = FontWeight.Bold))
            } else {
                Text(if (s.moving) "On the move" else "Between places", style = TextStyle(color = Ink, fontSize = 17.sp, fontWeight = FontWeight.Bold))
                Spacer(GlanceModifier.defaultWeight())
            }
        }
    }
}

class GoalsWidget : LifeWidget(DpSize(110.dp, 110.dp)) {
    @Composable override fun Content(context: Context, s: WidgetSnapshot) = Panel(context, "trends") {
        Column(GlanceModifier.fillMaxSize()) {
            Label("Goals this week")
            Spacer(GlanceModifier.height(6.dp))
            if (s.goals.isEmpty()) Text("Add goals on the Trends tab", style = TextStyle(color = Quiet, fontSize = 12.sp))
            s.goals.take(3).forEach { g ->
                Row(GlanceModifier.fillMaxWidth()) {
                    Text(g.label.substringBefore(":"), GlanceModifier.defaultWeight(), style = TextStyle(color = Ink, fontSize = 12.sp), maxLines = 1)
                    Text(g.value + if (g.met) " ✓" else "", style = TextStyle(color = if (g.met) Up else Ink, fontSize = 12.sp, fontWeight = FontWeight.Bold))
                }
                LinearProgressIndicator(g.fraction, GlanceModifier.fillMaxWidth().height(6.dp), color = c(g.color), backgroundColor = Track)
                Spacer(GlanceModifier.height(6.dp))
            }
        }
    }
}

class WeekWidget : LifeWidget(DpSize(250.dp, 180.dp)) {
    @Composable override fun Content(context: Context, s: WidgetSnapshot) = Panel(context, "trends") {
        Column(GlanceModifier.fillMaxSize()) {
            Row(GlanceModifier.fillMaxWidth()) {
                Box(GlanceModifier.defaultWeight()) { Label("This week so far") }
                Text("vs last week", style = TextStyle(color = Quiet, fontSize = 11.sp))
            }
            Spacer(GlanceModifier.height(6.dp))
            val max = (s.week.maxOfOrNull { it.ms } ?: 1L).coerceAtLeast(1L)
            s.week.take(5).forEach { w ->
                // Each in its own column: a widget shows only the first 10 things in one.
                Column(GlanceModifier.fillMaxWidth()) {
                    Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(w.name, GlanceModifier.defaultWeight(), style = TextStyle(color = Ink, fontSize = 12.5.sp), maxLines = 1)
                        Text(Fmt.duration(w.ms), style = TextStyle(color = Ink, fontSize = 12.5.sp, fontWeight = FontWeight.Bold))
                        Text(
                            w.deltaMs.let { if (it == null) "  –" else if (abs(it) < 60_000) "  same" else (if (it > 0) "  +" else "  −") + Fmt.duration(it) },
                            style = TextStyle(color = deltaColor(w.deltaMs), fontSize = 11.5.sp),
                        )
                    }
                    LinearProgressIndicator(w.ms.toFloat() / max, GlanceModifier.fillMaxWidth().height(6.dp), color = c(w.color), backgroundColor = Track)
                    Spacer(GlanceModifier.height(4.dp))
                }
            }
        }
    }
}

class MonthWidget : LifeWidget(DpSize(110.dp, 110.dp)) {
    @Composable override fun Content(context: Context, s: WidgetSnapshot) = Panel(context, "trends") {
        Column(GlanceModifier.fillMaxSize()) {
            Label(s.monthName)
            Spacer(GlanceModifier.height(4.dp))
            val cells = List(s.monthFirstWeekday - 1) { -1f } + s.month.map { it ?: -2f }
            cells.chunked(7).forEach { week ->
                Row(GlanceModifier.fillMaxWidth()) {
                    week.forEach { v ->
                        val dark = Looks.dark
                        val color = when {
                            v == -1f -> 0x00FFFFFFL
                            v == -2f -> if (dark) 0xFF26292E else 0xFFF3F3F1
                            v < 0.25f -> if (dark) 0xFF2B3650 else 0xFFDCE6F7
                            v < 0.5f -> if (dark) 0xFF3F5687 else 0xFFB5CBEF
                            v < 0.75f -> if (dark) 0xFF6284CC else 0xFF7FA3E3
                            else -> if (dark) 0xFF9DBBFF else 0xFF3B6FD8
                        }
                        Box(GlanceModifier.size(13.dp).padding(1.dp)) { Box(GlanceModifier.fillMaxSize().background(ColorProvider(Color(color.toInt()))).cornerRadius(2.dp)) {} }
                    }
                }
            }
            Spacer(GlanceModifier.defaultWeight())
            Text(if (Looks.dark) "Brighter = more time out" else "Darker = more time out", style = TextStyle(color = Quiet, fontSize = 10.sp))
        }
    }
}

class TravelWidget : LifeWidget(DpSize(250.dp, 110.dp)) {
    @Composable override fun Content(context: Context, s: WidgetSnapshot) = Panel(context, "trends") {
        Column(GlanceModifier.fillMaxSize()) {
            Row(GlanceModifier.fillMaxWidth()) {
                Box(GlanceModifier.defaultWeight()) { Label("Travel this month") }
                Text("vs last month", style = TextStyle(color = Quiet, fontSize = 11.sp))
            }
            Spacer(GlanceModifier.defaultWeight())
            if (s.travel.isEmpty()) Text("No trips yet this month", style = TextStyle(color = Quiet, fontSize = 13.sp))
            Row(GlanceModifier.fillMaxWidth()) {
                s.travel.forEach { t ->
                    Column(GlanceModifier.defaultWeight()) {
                        Text("%.0f km".format(t.km), style = TextStyle(color = Ink, fontSize = 18.sp, fontWeight = FontWeight.Bold))
                        Text(t.mode.lowercase(), style = TextStyle(color = Quiet, fontSize = 12.sp))
                        t.deltaKm?.let { Text((if (it >= 0) "+" else "−") + "%.0f km".format(abs(it)), style = TextStyle(color = if (it >= 0) Up else Down, fontSize = 11.5.sp)) }
                    }
                }
            }
            Spacer(GlanceModifier.defaultWeight())
            val extra = listOfNotNull(
                s.towns.takeIf { it > 0 }?.let { "$it ${if (it == 1) "town" else "towns"} visited" },
                s.longestKm.takeIf { it >= 1 }?.let { "longest trip %.0f km".format(it) },
            ).joinToString(" · ")
            if (extra.isNotEmpty()) Text(extra.replaceFirstChar { it.uppercase() }, style = TextStyle(color = Quiet, fontSize = 12.sp))
        }
    }
}

class NowFixWidget : LifeWidget(DpSize(250.dp, 110.dp)) {
    @Composable override fun Content(context: Context, s: WidgetSnapshot) = Panel(context, "timeline") {
        Column(GlanceModifier.fillMaxSize()) {
            Label("Now")
            Spacer(GlanceModifier.defaultWeight())
            if (s.nowPlace != null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Dot(s.nowColor); Spacer(GlanceModifier.width(6.dp))
                    Text(s.nowPlace, style = TextStyle(color = Ink, fontSize = 17.sp, fontWeight = FontWeight.Bold), maxLines = 1)
                }
                Text(listOfNotNull(s.nowCategory, Fmt.duration(s.nowMs) + " so far").joinToString(" · "), style = TextStyle(color = Quiet, fontSize = 12.sp), maxLines = 1)
            } else {
                Text(if (s.moving) "On the move" else "Between places", style = TextStyle(color = Ink, fontSize = 17.sp, fontWeight = FontWeight.Bold))
            }
            Spacer(GlanceModifier.defaultWeight())
            if (s.nowPlace != null) Row(GlanceModifier.fillMaxWidth(), horizontalAlignment = Alignment.End) {
                Box(GlanceModifier.background(Track).cornerRadius(18.dp).padding(horizontal = 14.dp, vertical = 8.dp).clickable(open(context, "timeline", "fix"))) {
                    Text("Change", style = TextStyle(color = Ink, fontSize = 13.sp))
                }
                Spacer(GlanceModifier.width(8.dp))
                Box(GlanceModifier.background(c(0xFF3B6FD8)).cornerRadius(18.dp).padding(horizontal = 14.dp, vertical = 8.dp).clickable(open(context, "timeline", "note"))) {
                    Text("Add note", style = TextStyle(color = White, fontSize = 13.sp, fontWeight = FontWeight.Bold))
                }
            }
        }
    }
}

/** Packed 4x2: today's colour strip, your latest visits, and this week and month against the last. */
class DayTimelineWidget : LifeWidget(DpSize(250.dp, 110.dp)) {
    @Composable override fun Content(context: Context, s: WidgetSnapshot) = Box(
        GlanceModifier.fillMaxSize().background(White).cornerRadius(24.dp).padding(horizontal = 14.dp, vertical = 11.dp).clickable(open(context, "timeline")),
    ) {
        Column(GlanceModifier.fillMaxSize()) {
            Column(GlanceModifier.fillMaxWidth()) {
                Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Box(GlanceModifier.defaultWeight()) { Label("Today") }
                    Text("${s.dayPlaces} ${if (s.dayPlaces == 1) "place" else "places"} · %.1f km · out ${short(s.dayOutMs)}".format(s.dayKm),
                        style = TextStyle(color = Quiet, fontSize = 11.sp), maxLines = 1)
                }
                Spacer(GlanceModifier.height(4.dp))
                Image(ImageProvider(dayStrip(s.daySegs, s.nowFrac)), contentDescription = "Today as a colour strip",
                    modifier = GlanceModifier.fillMaxWidth().height(13.dp), contentScale = ContentScale.FillBounds)
                Row(GlanceModifier.fillMaxWidth()) {
                    listOf("12am", "6am", "12pm", "6pm", "12am").forEachIndexed { i, t ->
                        Text(t, GlanceModifier.defaultWeight(), style = TextStyle(color = Quiet, fontSize = 9.sp,
                            textAlign = when (i) { 0 -> TextAlign.Start; 4 -> TextAlign.End; else -> TextAlign.Center }))
                    }
                }
            }
            Spacer(GlanceModifier.height(3.dp))
            Column(GlanceModifier.fillMaxWidth()) {
                if (s.dayVisits.isEmpty()) Text("No visits yet today", style = TextStyle(color = Quiet, fontSize = 12.sp))
                s.dayVisits.chunked(2).forEach { pair ->
                    Row(GlanceModifier.fillMaxWidth().padding(vertical = 1.dp)) {
                        pair.forEachIndexed { i, v ->
                            if (i == 1) Spacer(GlanceModifier.width(10.dp))
                            Row(GlanceModifier.defaultWeight(), verticalAlignment = Alignment.CenterVertically) {
                                Dot(v.color); Spacer(GlanceModifier.width(5.dp))
                                Text(v.name + if (v.now) ", now" else ", " + clock(v.startMs).substringBefore(" "), GlanceModifier.defaultWeight(),
                                    style = TextStyle(color = Ink, fontSize = 12.sp), maxLines = 1)
                                Text(short(v.ms), style = TextStyle(color = Ink, fontSize = 12.sp, fontWeight = FontWeight.Bold))
                            }
                        }
                        if (pair.size == 1) { Spacer(GlanceModifier.width(10.dp)); Box(GlanceModifier.defaultWeight()) {} }
                    }
                }
            }
            Spacer(GlanceModifier.defaultWeight())
            Compare("Week", s.week)
            Compare("Month", s.monthTotals)
        }
    }
}

/** One footer line: the top three categories and how each changed against the last period. */
@Composable
private fun Compare(title: String, slices: List<Slice>) {
    Row(GlanceModifier.fillMaxWidth().padding(top = 1.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("$title vs last", GlanceModifier.width(76.dp), style = TextStyle(color = Quiet, fontSize = 10.5.sp), maxLines = 1)
        if (slices.isEmpty()) Text("nothing yet", style = TextStyle(color = Quiet, fontSize = 10.5.sp))
        slices.take(3).forEach { w ->
            Row(GlanceModifier.defaultWeight(), verticalAlignment = Alignment.CenterVertically) {
                Text("${w.name} ", style = TextStyle(color = Ink, fontSize = 10.5.sp), maxLines = 1)
                Text(signed(w.deltaMs), style = TextStyle(color = deltaColor(w.deltaMs), fontSize = 10.5.sp, fontWeight = FontWeight.Bold), maxLines = 1)
            }
        }
    }
}

/** Packed 4x2: now, time out each day, goals, and every category this week and month against the last. */
class WeekGlanceWidget : LifeWidget(DpSize(250.dp, 110.dp)) {
    @Composable override fun Content(context: Context, s: WidgetSnapshot) = Box(
        GlanceModifier.fillMaxSize().background(White).cornerRadius(24.dp).padding(horizontal = 14.dp, vertical = 11.dp).clickable(open(context, "trends")),
    ) {
        Row(GlanceModifier.fillMaxSize()) {
            Column(GlanceModifier.defaultWeight().fillMaxSize()) {
                Column(GlanceModifier.fillMaxWidth().clickable(open(context, "timeline"))) {
                    Label("Now")
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Dot(s.nowColor); Spacer(GlanceModifier.width(5.dp))
                        Text(s.nowPlace ?: if (s.moving) "On the move" else "Between places",
                            style = TextStyle(color = Ink, fontSize = 14.sp, fontWeight = FontWeight.Bold), maxLines = 1)
                    }
                    if (s.nowPlace != null) Text(listOfNotNull(s.nowSinceMs?.let { clock(it) }, short(s.nowMs)).joinToString(" · "),
                        style = TextStyle(color = Quiet, fontSize = 10.5.sp), maxLines = 1)
                }
                Spacer(GlanceModifier.defaultWeight())
                Column(GlanceModifier.fillMaxWidth()) {
                    Label("Out each day")
                    Spacer(GlanceModifier.height(2.dp))
                    val todayIndex = s.outByDay.indexOfLast { it != null }
                    Image(ImageProvider(dayBars(s.outByDay, todayIndex)), contentDescription = "Hours out each day this week",
                        modifier = GlanceModifier.fillMaxWidth().height(22.dp), contentScale = ContentScale.FillBounds)
                    Row(GlanceModifier.fillMaxWidth()) {
                        listOf("M", "T", "W", "T", "F", "S", "S").forEachIndexed { i, d ->
                            Text(d, GlanceModifier.defaultWeight(), style = TextStyle(color = if (i == todayIndex) Ink else Quiet, fontSize = 9.sp,
                                fontWeight = if (i == todayIndex) FontWeight.Bold else FontWeight.Normal, textAlign = TextAlign.Center))
                        }
                    }
                }
                Spacer(GlanceModifier.defaultWeight())
                Column(GlanceModifier.fillMaxWidth()) {
                    s.goals.take(1).forEach { g ->
                        Row(GlanceModifier.fillMaxWidth()) {
                            Text(g.label.substringBefore(":"), GlanceModifier.defaultWeight(), style = TextStyle(color = Ink, fontSize = 10.5.sp), maxLines = 1)
                            Text(g.value + if (g.met) " ✓" else "", style = TextStyle(color = if (g.met) Up else Ink, fontSize = 10.5.sp, fontWeight = FontWeight.Bold))
                        }
                        LinearProgressIndicator(g.fraction, GlanceModifier.fillMaxWidth().height(4.dp), color = c(g.color), backgroundColor = Track)
                    }
                    if (s.goals.isEmpty()) Text("%.0f km · ${s.weekPlaces} places".format(s.weekKm), style = TextStyle(color = Quiet, fontSize = 10.5.sp), maxLines = 1)
                }
            }
            Spacer(GlanceModifier.width(12.dp))
            Column(GlanceModifier.defaultWeight().fillMaxSize()) {
                Row(GlanceModifier.fillMaxWidth()) {
                    Box(GlanceModifier.defaultWeight()) { Label("This week") }
                    Text("vs wk", GlanceModifier.width(36.dp), style = TextStyle(color = Quiet, fontSize = 9.5.sp, textAlign = TextAlign.End))
                    Text("vs mo", GlanceModifier.width(36.dp), style = TextStyle(color = Quiet, fontSize = 9.5.sp, textAlign = TextAlign.End))
                }
                Spacer(GlanceModifier.height(2.dp))
                val month = s.monthTotals.associateBy { it.name }
                Column(GlanceModifier.fillMaxWidth()) {
                    if (s.week.isEmpty()) Text("Nothing yet this week", style = TextStyle(color = Quiet, fontSize = 11.sp))
                    s.week.take(5).forEach { w ->
                        Row(GlanceModifier.fillMaxWidth().padding(vertical = 0.5.dp), verticalAlignment = Alignment.CenterVertically) {
                            Dot(w.color); Spacer(GlanceModifier.width(4.dp))
                            Text(w.name, GlanceModifier.defaultWeight(), style = TextStyle(color = Ink, fontSize = 11.sp), maxLines = 1)
                            Spacer(GlanceModifier.width(4.dp))
                            Text(short(w.ms), style = TextStyle(color = Ink, fontSize = 11.sp, fontWeight = FontWeight.Bold), maxLines = 1)
                            Text(signed(w.deltaMs), GlanceModifier.width(36.dp), style = TextStyle(color = deltaColor(w.deltaMs), fontSize = 10.sp, textAlign = TextAlign.End), maxLines = 1)
                            val m = month[w.name].let { if (it == null) 0L else it.deltaMs }
                            Text(signed(m), GlanceModifier.width(36.dp), style = TextStyle(color = deltaColor(m), fontSize = 10.sp, textAlign = TextAlign.End), maxLines = 1)
                        }
                    }
                }
                Spacer(GlanceModifier.defaultWeight())
                Text("%.0f km travelled".format(s.weekKm) + (s.weekKmDelta?.let { (if (it >= 0) " (+" else " (−") + "%.0f)".format(abs(it)) } ?: "") + " · ${s.weekPlaces} places",
                    style = TextStyle(color = Quiet, fontSize = 10.sp), maxLines = 1)
            }
        }
    }
}

class TodayWidgetReceiver : GlanceAppWidgetReceiver() { override val glanceAppWidget: GlanceAppWidget = TodayWidget() }
class NowWidgetReceiver : GlanceAppWidgetReceiver() { override val glanceAppWidget: GlanceAppWidget = NowWidget() }
class GoalsWidgetReceiver : GlanceAppWidgetReceiver() { override val glanceAppWidget: GlanceAppWidget = GoalsWidget() }
class WeekWidgetReceiver : GlanceAppWidgetReceiver() { override val glanceAppWidget: GlanceAppWidget = WeekWidget() }
class MonthWidgetReceiver : GlanceAppWidgetReceiver() { override val glanceAppWidget: GlanceAppWidget = MonthWidget() }
class TravelWidgetReceiver : GlanceAppWidgetReceiver() { override val glanceAppWidget: GlanceAppWidget = TravelWidget() }
class NowFixWidgetReceiver : GlanceAppWidgetReceiver() { override val glanceAppWidget: GlanceAppWidget = NowFixWidget() }
class DayTimelineWidgetReceiver : GlanceAppWidgetReceiver() { override val glanceAppWidget: GlanceAppWidget = DayTimelineWidget() }
class WeekGlanceWidgetReceiver : GlanceAppWidgetReceiver() { override val glanceAppWidget: GlanceAppWidget = WeekGlanceWidget() }

object WidgetUpdater {
    private val all: List<GlanceAppWidget> get() = listOf(TodayWidget(), NowWidget(), GoalsWidget(), WeekWidget(), MonthWidget(), TravelWidget(), NowFixWidget(), DayTimelineWidget(), WeekGlanceWidget())

    suspend fun updateAll(context: Context) { all.forEach { runCatching { it.updateAll(context) } } }

    /** Publishes the picker previews (Android 15+). Rate-limited by Android, so only once per app version. */
    suspend fun publishPreviews(context: Context) {
        if (android.os.Build.VERSION.SDK_INT < 35) return
        val prefs = context.getSharedPreferences("widgets", Context.MODE_PRIVATE)
        val version = context.packageManager.getPackageInfo(context.packageName, 0).longVersionCode
        val key = "previewsDone_$version"
        val done = prefs.getStringSet(key, emptySet())!!.toMutableSet()
        val m = GlanceAppWidgetManager(context)
        listOf(
            TodayWidgetReceiver::class, NowWidgetReceiver::class, GoalsWidgetReceiver::class, WeekWidgetReceiver::class,
            MonthWidgetReceiver::class, TravelWidgetReceiver::class, NowFixWidgetReceiver::class,
            DayTimelineWidgetReceiver::class, WeekGlanceWidgetReceiver::class,
        ).filter { it.java.name !in done }.forEach { r ->
            // Returns false when Android's rate limit says "not now"; we try the rest on a later start.
            val ok = runCatching { m.setWidgetPreviews(r) }.getOrDefault(false)
            if (ok != false) done += r.java.name
        }
        prefs.edit().putStringSet(key, done).apply()
    }
}

package app.lifedata.widget

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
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
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import app.lifedata.ui.Fmt
import app.lifedata.ui.MainActivity
import java.time.Instant
import java.time.ZoneId
import kotlin.math.abs

// ---- Shared look ---------------------------------------------------------------------------

private val White = ColorProvider(Color.White)
private val Ink = ColorProvider(Color(0xFF1A1A1A))
private val Quiet = ColorProvider(Color(0xFF5F6368))
private val Track = ColorProvider(Color(0xFFEDEDEA))
private fun c(argb: Long) = ColorProvider(Color(argb.toInt()))
private val Up = ColorProvider(Color(0xFF1E7B44))
private val Down = ColorProvider(Color(0xFFB3261E))

private fun open(context: Context, screen: String, action: String? = null) = actionStartActivity(
    Intent(context, MainActivity::class.java)
        .putExtra("open", screen).apply { action?.let { putExtra("visitAction", it) } }
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
)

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
    p.color = 0xFFEDEDEA.toInt(); cv.drawArc(r, 0f, 360f, false, p)
    val total = slices.sumOf { it.ms }.toFloat()
    if (total > 0) {
        var a = -90f
        slices.forEach { s ->
            val sweep = s.ms / total * 360f
            p.color = s.color.toInt(); cv.drawArc(r, a, (sweep - 1.5f).coerceAtLeast(0.5f), false, p); a += sweep
        }
    }
    return bmp
}

private fun clock(ms: Long) = Fmt.clock(ms, ZoneId.systemDefault())

// ---- Widgets -------------------------------------------------------------------------------

/** Base: loads real data for the home screen, sample data for the picker preview. */
abstract class LifeWidget(private val previewSize: DpSize) : GlanceAppWidget() {
    override val sizeMode = SizeMode.Exact
    override val previewSizeMode = SizeMode.Responsive(setOf(previewSize))

    @Composable abstract fun Content(context: Context, s: WidgetSnapshot)

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val s = runCatching { WidgetSnapshot.load(context) }.getOrElse { WidgetSnapshot.sample().copy(nowPlace = null, today = emptyList(), week = emptyList(), goals = emptyList(), travel = emptyList()) }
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
                Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(w.name, GlanceModifier.defaultWeight(), style = TextStyle(color = Ink, fontSize = 12.5.sp), maxLines = 1)
                    Text(Fmt.duration(w.ms), style = TextStyle(color = Ink, fontSize = 12.5.sp, fontWeight = FontWeight.Bold))
                    Text(
                        if (abs(w.deltaMs) < 60_000) "  same" else (if (w.deltaMs > 0) "  +" else "  −") + Fmt.duration(w.deltaMs),
                        style = TextStyle(color = if (w.deltaMs >= 0) Up else Down, fontSize = 11.5.sp),
                    )
                }
                LinearProgressIndicator(w.ms.toFloat() / max, GlanceModifier.fillMaxWidth().height(6.dp), color = c(w.color), backgroundColor = Track)
                Spacer(GlanceModifier.height(4.dp))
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
                        val color = when {
                            v == -1f -> 0x00FFFFFFL
                            v == -2f -> 0xFFF3F3F1
                            v < 0.25f -> 0xFFDCE6F7
                            v < 0.5f -> 0xFFB5CBEF
                            v < 0.75f -> 0xFF7FA3E3
                            else -> 0xFF3B6FD8
                        }
                        Box(GlanceModifier.size(13.dp).padding(1.dp)) { Box(GlanceModifier.fillMaxSize().background(c(color)).cornerRadius(2.dp)) {} }
                    }
                }
            }
            Spacer(GlanceModifier.defaultWeight())
            Text("Darker = more time out", style = TextStyle(color = Quiet, fontSize = 10.sp))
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
                        Text((if (t.deltaKm >= 0) "+" else "−") + "%.0f km".format(abs(t.deltaKm)), style = TextStyle(color = if (t.deltaKm >= 0) Up else Down, fontSize = 11.5.sp))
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

class TodayWidgetReceiver : GlanceAppWidgetReceiver() { override val glanceAppWidget: GlanceAppWidget = TodayWidget() }
class NowWidgetReceiver : GlanceAppWidgetReceiver() { override val glanceAppWidget: GlanceAppWidget = NowWidget() }
class GoalsWidgetReceiver : GlanceAppWidgetReceiver() { override val glanceAppWidget: GlanceAppWidget = GoalsWidget() }
class WeekWidgetReceiver : GlanceAppWidgetReceiver() { override val glanceAppWidget: GlanceAppWidget = WeekWidget() }
class MonthWidgetReceiver : GlanceAppWidgetReceiver() { override val glanceAppWidget: GlanceAppWidget = MonthWidget() }
class TravelWidgetReceiver : GlanceAppWidgetReceiver() { override val glanceAppWidget: GlanceAppWidget = TravelWidget() }
class NowFixWidgetReceiver : GlanceAppWidgetReceiver() { override val glanceAppWidget: GlanceAppWidget = NowFixWidget() }

object WidgetUpdater {
    private val all: List<GlanceAppWidget> get() = listOf(TodayWidget(), NowWidget(), GoalsWidget(), WeekWidget(), MonthWidget(), TravelWidget(), NowFixWidget())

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
        ).filter { it.java.name !in done }.forEach { r ->
            // Returns false when Android's rate limit says "not now"; we try the rest on a later start.
            val ok = runCatching { m.setWidgetPreviews(r) }.getOrDefault(false)
            if (ok != false) done += r.java.name
        }
        prefs.edit().putStringSet(key, done).apply()
    }
}

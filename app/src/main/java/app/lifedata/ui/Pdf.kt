package app.lifedata.ui

import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import androidx.core.content.FileProvider
import java.io.File
import java.io.OutputStream
import kotlin.math.cos

/** Lays a report out on A4 pages, top to bottom, starting a new page whenever something doesn't fit. */
class Pdf {
    private val doc = PdfDocument()
    private var page: PdfDocument.Page? = null
    private var number = 0
    private var y = TOP
    private val canvas: Canvas get() = page!!.canvas

    private fun paint(size: Float, color: Int = INK, bold: Boolean = false, align: Paint.Align = Paint.Align.LEFT) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = size; this.color = color; textAlign = align; typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
    }
    private fun fill(color: Int) = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }

    private fun room(height: Float) {
        if (page != null && y + height <= BOTTOM) return
        page?.let(doc::finishPage)
        page = doc.startPage(PdfDocument.PageInfo.Builder(WIDTH.toInt(), HEIGHT.toInt(), ++number).create())
        y = TOP
    }

    fun title(text: String, detail: String) {
        room(60f)
        canvas.drawText(text, LEFT, y + 22, paint(22f, bold = true))
        canvas.drawText(detail, LEFT, y + 40, paint(11f, QUIET))
        y += 58
    }

    fun heading(text: String) {
        room(60f) // with at least a row of what follows it
        y += 12
        canvas.drawText(text.uppercase(), LEFT, y + 10, paint(9.5f, QUIET, bold = true))
        y += 18
    }

    /** Text that runs over as many lines as it needs. */
    fun text(text: String, quiet: Boolean = false) {
        val p = paint(11f, if (quiet) QUIET else INK)
        var line = ""
        fun put() { room(16f); canvas.drawText(line, LEFT, y + 11, p); y += 16 }
        for (w in text.split(' ')) if (line.isEmpty() || p.measureText("$line $w") <= RIGHT - LEFT) line = if (line.isEmpty()) w else "$line $w" else { put(); line = w }
        put()
    }

    /** Figures side by side, each over its label. */
    fun figures(list: List<Pair<String, String>>) {
        room(44f)
        val w = (RIGHT - LEFT) / list.size
        list.forEachIndexed { i, (label, value) ->
            canvas.drawText(value, LEFT + i * w, y + 18, paint(17f, bold = true))
            canvas.drawText(label, LEFT + i * w, y + 32, paint(10f, QUIET))
        }
        y += 44
    }

    fun row(left: String, right: String, dot: Long? = null) {
        room(19f)
        dot?.let { canvas.drawCircle(LEFT + 4, y + 9, 4f, fill(it.toInt())) }
        val at = if (dot != null) LEFT + 16 else LEFT
        val end = paint(11f, bold = true, align = Paint.Align.RIGHT)
        canvas.drawText(fit(left, paint(11f), RIGHT - at - end.measureText(right) - 12), at, y + 13, paint(11f))
        canvas.drawText(right, RIGHT, y + 13, end)
        y += 19
    }

    /** The first column is lined up on the left and the others on the right. The last row is the total. */
    fun table(header: List<String>, rows: List<List<String>>) {
        val first = 96f; val w = (RIGHT - LEFT - first) / (header.size - 1)
        fun line(cells: List<String>, color: Int, bold: Boolean) {
            room(20f)
            cells.forEachIndexed { i, c ->
                if (i == 0) canvas.drawText(c, LEFT, y + 14, paint(11f, color, bold)) else canvas.drawText(c, LEFT + first + i * w, y + 14, paint(11f, color, bold, Paint.Align.RIGHT))
            }
            y += 20
            canvas.drawRect(LEFT, y - 0.5f, RIGHT, y, fill(LINE))
        }
        line(header.map { fit(it, paint(11f), if (it == header[0]) first else w - 6) }, QUIET, false)
        rows.forEachIndexed { i, r -> line(r, INK, i == rows.lastIndex) }
        y += 8
    }

    /** Bars in two shades: [first] of each is dark, the rest pale. */
    fun bars(rows: List<Triple<String, Int, Int>>, color: Long) {
        val max = rows.maxOfOrNull { it.second + it.third }?.coerceAtLeast(1) ?: return
        for ((label, a, b) in rows) {
            room(16f)
            canvas.drawText(label, LEFT, y + 10, paint(10f, QUIET))
            val scale = (RIGHT - LEFT - 60) / max; val x = LEFT + 60
            canvas.drawRect(x, y + 2, x + a * scale, y + 11, fill(color.toInt()))
            canvas.drawRect(x + a * scale, y + 2, x + (a + b) * scale, y + 11, fill(color.toInt()).apply { alpha = 100 })
            y += 16
        }
    }

    /** The shape of a route, without a map under it. */
    fun route(points: List<Pair<Double, Double>>, color: Long) {
        if (points.size < 2) return
        val h = 130f; room(h + 8)
        canvas.drawRoundRect(RectF(LEFT, y, RIGHT, y + h), 8f, 8f, fill(PALE))
        val shrink = cos(Math.toRadians(points[0].first))
        val xs = points.map { it.second * shrink }; val ys = points.map { -it.first }
        val pad = 14f
        val scale = minOf((RIGHT - LEFT - 2 * pad) / (xs.max() - xs.min()).coerceAtLeast(1e-6), (h - 2 * pad) / (ys.max() - ys.min()).coerceAtLeast(1e-6))
        val ox = (LEFT + RIGHT) / 2 - (xs.max() + xs.min()) / 2 * scale; val oy = y + h / 2 - (ys.max() + ys.min()) / 2 * scale
        fun x(i: Int) = (ox + xs[i] * scale).toFloat()
        fun y(i: Int) = (oy + ys[i] * scale).toFloat()
        val path = Path().apply { moveTo(x(0), y(0)); for (i in 1..xs.lastIndex) lineTo(x(i), y(i)) }
        canvas.drawPath(path, fill(color.toInt()).apply { style = Paint.Style.STROKE; strokeWidth = 2.5f; strokeJoin = Paint.Join.ROUND })
        canvas.drawCircle(x(0), y(0), 4f, fill(START)); canvas.drawCircle(x(xs.lastIndex), y(xs.lastIndex), 4f, fill(END))
        y += h + 8
    }

    fun write(out: OutputStream) {
        room(0f)
        doc.finishPage(page!!)
        try { doc.writeTo(out) } finally { doc.close() }
    }

    private fun fit(text: String, p: Paint, width: Float): String {
        if (p.measureText(text) <= width) return text
        var n = text.length
        while (n > 1 && p.measureText(text.take(n).trimEnd() + "…") > width) n--
        return text.take(n).trimEnd() + "…"
    }

    companion object {
        private const val WIDTH = 595f; private const val HEIGHT = 842f
        private const val LEFT = 48f; private const val RIGHT = WIDTH - 48f; private const val TOP = 48f; private const val BOTTOM = HEIGHT - 48f
        private val INK = Color.rgb(26, 26, 26); private val QUIET = Color.rgb(95, 99, 104); private val LINE = Color.rgb(225, 225, 220); private val PALE = Color.rgb(241, 243, 240)
        private val START = Color.rgb(30, 123, 68); private val END = Color.rgb(179, 38, 30)

        /** Offers [pdf] to your other apps. The copy made for that is replaced by the next one. */
        fun share(context: Context, name: String, pdf: Pdf) {
            val dir = File(context.cacheDir, "share").apply { deleteRecursively(); mkdirs() }
            val file = File(dir, name).apply { outputStream().use { pdf.write(it) } }
            val uri = FileProvider.getUriForFile(context, context.packageName + ".files", file)
            val send = Intent(Intent.ACTION_SEND).setType("application/pdf").putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            send.clipData = android.content.ClipData.newRawUri(null, uri)
            context.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }
}

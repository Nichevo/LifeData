package app.lifedata.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.lifedata.core.CategoryNode
import app.lifedata.core.CategoryTree


@Composable
fun Card(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier
            .fillMaxWidth()
            .background(Paper, RoundedCornerShape(16.dp))
            .border(1.dp, Line, RoundedCornerShape(16.dp))
            .padding(vertical = 4.dp),
        content = content,
    )
}

@Composable
fun ScreenTitle(title: String, subtitle: String? = null) {
    Column(Modifier.padding(top = 20.dp, bottom = 12.dp)) {
        subtitle?.let { Text(it, color = Quiet, fontSize = 13.sp, fontWeight = FontWeight.Medium) }
        Text(title, color = Ink, fontSize = 28.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
fun Dot(color: Color, size: Dp = 12.dp) = Box(Modifier.size(size).background(color, RoundedCornerShape(4.dp)))

@Composable
fun Donut(slices: List<Pair<Color, Float>>, modifier: Modifier = Modifier, stroke: Dp = 26.dp) {
    Canvas(modifier) {
        val total = slices.sumOf { it.second.toDouble() }.toFloat().takeIf { it > 0f }
        val w = stroke.toPx()
        val d = size.minDimension - w
        val tl = Offset((size.width - d) / 2, (size.height - d) / 2)
        if (total == null) {
            drawArc(Line, 0f, 360f, false, tl, Size(d, d), style = Stroke(w))
            return@Canvas
        }
        var start = -90f
        for ((c, v) in slices) {
            val sweep = v / total * 360f
            drawArc(c, start, sweep, false, tl, Size(d, d), style = Stroke(w))
            start += sweep
        }
    }
}

@Composable
fun TotalRow(
    color: Color, name: String, value: String, trailing: String? = null,
    trailingColor: Color = Quiet, selected: Boolean = false, detail: String? = null, /** Part of the row above. */ part: Boolean = false, onClick: (() -> Unit)? = null,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 44.dp)
            .background(if (selected) Tint else Color.Transparent)
            .let { if (onClick != null) it.clickable(onClick = onClick) else it }
            .padding(start = if (part) 34.dp else 14.dp, end = 14.dp, top = if (part) 4.dp else 8.dp, bottom = if (part) 4.dp else 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Dot(color)
        Column(Modifier.weight(1f)) {
            Text(name, color = Ink, fontSize = 15.sp, fontWeight = FontWeight.Medium)
            detail?.let { Text(it, color = Quiet, fontSize = 12.5.sp) }
        }
        Text(value, color = Ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        trailing?.let { Text(it, Modifier.width(84.dp), color = trailingColor, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, textAlign = androidx.compose.ui.text.style.TextAlign.End) }
    }
}

/** Pick any category or group; groups are indented under their parent. */
@Composable
fun CategoryPickerDialog(tree: CategoryTree, title: String, onPick: (CategoryNode) -> Unit, onDismiss: () -> Unit) {
    val rows = buildList {
        fun walk(n: CategoryNode, depth: Int) {
            add(n to depth)
            tree.childrenOf(n.id).forEach { walk(it, depth + 1) }
        }
        tree.roots().forEach { walk(it, 0) }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            LazyColumn {
                items(rows) { (n, depth) ->
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 44.dp).clickable { onPick(n) }.padding(start = (depth * 20).dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(Modifier.size(10.dp).background(Fmt.color(n.colorArgb), CircleShape))
                        Spacer(Modifier.width(10.dp))
                        Text(n.name, fontSize = 15.sp)
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
fun SectionLabel(text: String) =
    Text(text.uppercase(), Modifier.padding(top = 14.dp, bottom = 6.dp), color = Quiet, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)

@Composable
fun lifeDataColors() = if (!Looks.dark) MaterialTheme.colorScheme.copy(primary = Accent, background = Ground, surface = Paper) else darkColorScheme(
    primary = Accent, onPrimary = Color(0xFF10244F), background = Ground, onBackground = Ink, surface = Paper, onSurface = Ink, surfaceVariant = Tint, onSurfaceVariant = Quiet,
    secondaryContainer = Color(0xFF34497A), onSecondaryContainer = Color(0xFFE3EBFF), outline = Color(0xFF6B7078), outlineVariant = Line, surfaceTint = Paper,
    surfaceContainerLowest = Ground, surfaceContainerLow = Paper, surfaceContainer = Paper, surfaceContainerHigh = Color(0xFF26292E), surfaceContainerHighest = Track,
    inverseSurface = Ink, inverseOnSurface = Ground, inversePrimary = Color(0xFF3B6FD8),
)

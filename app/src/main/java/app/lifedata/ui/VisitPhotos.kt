package app.lifedata.ui

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.Size
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.ZoneId

private val photoPermission = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_IMAGES else Manifest.permission.READ_EXTERNAL_STORAGE

/** A photo from the phone's gallery (nothing is copied), with a preview-sized image. */
data class Photo(val uri: Uri, val takenMs: Long, val thumb: Bitmap?)

/** Asks for gallery access if needed, then loads the photos taken between the two times, or [limit] of them spread over it. */
@Composable
fun rememberPhotos(startMs: Long, endMs: Long, limit: Int = 60): Pair<List<Photo>?, (() -> Unit)?> {
    val context = LocalContext.current
    var allowed by remember { mutableStateOf(ContextCompat.checkSelfPermission(context, photoPermission) == PackageManager.PERMISSION_GRANTED) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed = it }
    var photos by remember(startMs, endMs) { mutableStateOf<List<Photo>?>(null) }
    LaunchedEffect(startMs, endMs, allowed) { if (allowed) photos = withContext(Dispatchers.IO) { loadPhotos(context, startMs, endMs, limit) } }
    return photos to (if (allowed) null else ({ ask.launch(photoPermission) }))
}

/** Photos you took during a visit or trip: a row of large previews; tap one to see it full screen. */
@Composable
fun VisitPhotos(startMs: Long, endMs: Long) {
    val (photos, askAccess) = rememberPhotos(startMs, endMs)
    if (askAccess != null) { TextButton(onClick = askAccess) { Text("Show photos I took") }; return }
    PhotoStrip(photos ?: return)
}

@Composable
fun PhotoStrip(list: List<Photo>, height: Int = 150) {
    var open by remember { mutableStateOf<Int?>(null) }
    if (list.isEmpty()) { Text("No photos taken during this time.", color = Quiet, fontSize = 12.sp); return }
    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(vertical = 6.dp)) {
        itemsIndexed(list) { i, p ->
            p.thumb?.let {
                val ratio = (it.width.toFloat() / it.height).coerceIn(0.6f, 1.8f)
                Image(it.asImageBitmap(), contentDescription = "Photo", contentScale = ContentScale.Crop,
                    modifier = Modifier.height(height.dp).width((height * ratio).dp).clip(RoundedCornerShape(12.dp)).clickable { open = i })
            }
        }
    }
    open?.let { PhotoViewer(list, it) { open = null } }
}

/** Full-screen photos: swipe between them, pinch to zoom, open in your gallery app. */
@Composable
fun PhotoViewer(list: List<Photo>, start: Int, onClose: () -> Unit) {
    val context = LocalContext.current
    val pager = rememberPagerState(initialPage = start) { list.size }
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            HorizontalPager(pager, Modifier.fillMaxSize()) { page ->
                val p = list[page]
                var big by remember(p.uri) { mutableStateOf(p.thumb) }
                LaunchedEffect(p.uri) {
                    withContext(Dispatchers.IO) { runCatching { context.contentResolver.loadThumbnail(p.uri, Size(2048, 2048), null) }.getOrNull() }?.let { big = it }
                }
                var scale by remember(p.uri) { mutableFloatStateOf(1f) }
                var dx by remember(p.uri) { mutableFloatStateOf(0f) }
                var dy by remember(p.uri) { mutableFloatStateOf(0f) }
                big?.let {
                    Image(it.asImageBitmap(), contentDescription = "Photo", contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize()
                            .pointerInput(p.uri) {
                                detectTransformGestures { _, pan, zoom, _ ->
                                    scale = (scale * zoom).coerceIn(1f, 5f)
                                    if (scale > 1f) { dx += pan.x; dy += pan.y } else { dx = 0f; dy = 0f }
                                }
                            }
                            .graphicsLayer(scaleX = scale, scaleY = scale, translationX = dx, translationY = dy))
                }
            }
            Row(Modifier.fillMaxWidth().align(Alignment.TopCenter).background(Color(0x88000000)).padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onClose) { Text("Close", color = Color.White) }
                val p = list[pager.currentPage]
                Text("${pager.currentPage + 1} of ${list.size} · ${if (list.last().takenMs - list.first().takenMs > 86_400_000L) Fmt.dayAndClock(p.takenMs, ZoneId.systemDefault()) else Fmt.clock(p.takenMs, ZoneId.systemDefault())}", color = Color.White, fontSize = 14.sp,
                    modifier = Modifier.weight(1f))
                TextButton(onClick = {
                    context.startActivity(Intent(Intent.ACTION_VIEW, p.uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
                }) { Text("Open in gallery", color = Color.White) }
            }
        }
    }
}

/** How many photos were taken between the two times; 0 without gallery access. */
fun photoCount(context: Context, startMs: Long, endMs: Long): Int {
    if (ContextCompat.checkSelfPermission(context, photoPermission) != PackageManager.PERMISSION_GRANTED) return 0
    return context.contentResolver.query(
        MediaStore.Images.Media.EXTERNAL_CONTENT_URI, arrayOf(MediaStore.Images.Media._ID),
        "${MediaStore.Images.Media.DATE_TAKEN} >= ? AND ${MediaStore.Images.Media.DATE_TAKEN} < ?",
        arrayOf(startMs.toString(), endMs.toString()), null,
    )?.use { it.count } ?: 0
}

private fun loadPhotos(context: Context, startMs: Long, endMs: Long, limit: Int): List<Photo> {
    val all = mutableListOf<Pair<Long, Long>>()
    val proj = arrayOf(MediaStore.Images.Media._ID, MediaStore.Images.Media.DATE_TAKEN)
    context.contentResolver.query(
        MediaStore.Images.Media.EXTERNAL_CONTENT_URI, proj,
        "${MediaStore.Images.Media.DATE_TAKEN} >= ? AND ${MediaStore.Images.Media.DATE_TAKEN} < ?",
        arrayOf(startMs.toString(), endMs.toString()), "${MediaStore.Images.Media.DATE_TAKEN} ASC",
    )?.use { c ->
        while (c.moveToNext()) all += c.getLong(0) to c.getLong(1)
    }
    val some = if (all.size <= limit) all else List(limit) { all[(it.toLong() * all.size / limit).toInt()] }
    return some.map { (id, taken) ->
        val uri = ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id)
        Photo(uri, taken, runCatching { context.contentResolver.loadThumbnail(uri, Size(480, 480), null) }.getOrNull())
    }
}

/** A small round version of a photo with a white ring, for showing on the map. */
fun mapBadge(src: Bitmap, px: Int = 160): Bitmap {
    val out = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
    val c = android.graphics.Canvas(out)
    val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
    p.color = android.graphics.Color.WHITE; c.drawCircle(px / 2f, px / 2f, px / 2f, p)
    val side = minOf(src.width, src.height)
    val srcRect = android.graphics.Rect((src.width - side) / 2, (src.height - side) / 2, (src.width + side) / 2, (src.height + side) / 2)
    val inset = px * 0.08f
    val dst = android.graphics.RectF(inset, inset, px - inset, px - inset)
    val path = android.graphics.Path().apply { addOval(dst, android.graphics.Path.Direction.CW) }
    c.save(); c.clipPath(path); c.drawBitmap(src, srcRect, dst, p); c.restore()
    return out
}

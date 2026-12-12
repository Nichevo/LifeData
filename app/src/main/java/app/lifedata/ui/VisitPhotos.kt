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
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val photoPermission = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_IMAGES else Manifest.permission.READ_EXTERNAL_STORAGE

/** Photos you took during a visit, straight from the phone's gallery (nothing is copied). */
@Composable
fun VisitPhotos(startMs: Long, endMs: Long) {
    val context = LocalContext.current
    var allowed by remember { mutableStateOf(ContextCompat.checkSelfPermission(context, photoPermission) == PackageManager.PERMISSION_GRANTED) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed = it }
    if (!allowed) {
        TextButton(onClick = { ask.launch(photoPermission) }) { Text("Show photos I took here") }
        return
    }
    var photos by remember(startMs, endMs) { mutableStateOf<List<Pair<Uri, Bitmap?>>?>(null) }
    LaunchedEffect(startMs, endMs) { photos = withContext(Dispatchers.IO) { loadPhotos(context, startMs, endMs) } }
    val list = photos ?: return
    if (list.isEmpty()) { Text("No photos taken during this visit.", color = Quiet, fontSize = 12.sp); return }
    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        items(list) { (uri, bmp) ->
            bmp?.let {
                Image(it.asImageBitmap(), contentDescription = "Photo", contentScale = ContentScale.Crop,
                    modifier = Modifier.size(72.dp).clip(RoundedCornerShape(8.dp)).clickable {
                        context.startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
                    })
            }
        }
    }
}

private fun loadPhotos(context: Context, startMs: Long, endMs: Long): List<Pair<Uri, Bitmap?>> {
    val out = mutableListOf<Pair<Uri, Bitmap?>>()
    val proj = arrayOf(MediaStore.Images.Media._ID)
    context.contentResolver.query(
        MediaStore.Images.Media.EXTERNAL_CONTENT_URI, proj,
        "${MediaStore.Images.Media.DATE_TAKEN} >= ? AND ${MediaStore.Images.Media.DATE_TAKEN} < ?",
        arrayOf(startMs.toString(), endMs.toString()), "${MediaStore.Images.Media.DATE_TAKEN} ASC",
    )?.use { c ->
        while (c.moveToNext() && out.size < 30) {
            val uri = ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, c.getLong(0))
            out += uri to runCatching { context.contentResolver.loadThumbnail(uri, Size(240, 240), null) }.getOrNull()
        }
    }
    return out
}

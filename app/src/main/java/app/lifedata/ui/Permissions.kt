package app.lifedata.ui

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver

/** What Android lets LifeData do just now. */
class Allowed(context: Context) {
    val location = granted(context, Manifest.permission.ACCESS_FINE_LOCATION)
    val background = granted(context, Manifest.permission.ACCESS_BACKGROUND_LOCATION)
    val activity = granted(context, Manifest.permission.ACTIVITY_RECOGNITION)
    val notifications = Build.VERSION.SDK_INT < 33 || granted(context, Manifest.permission.POST_NOTIFICATIONS)
    val battery = context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName)
    /** "Restricted" in the app's battery settings: worse than not being left alone, and only changed there. */
    val restricted = context.getSystemService(ActivityManager::class.java).isBackgroundRestricted

    private fun granted(c: Context, p: String) = ContextCompat.checkSelfPermission(c, p) == PackageManager.PERMISSION_GRANTED
}

/** Goes up each time the screen comes back into view, after a trip to the phone's settings, say. */
@Composable
fun rememberReturns(): Int {
    var returns by remember { mutableIntStateOf(0) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val obs = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) returns++ }
        lifecycle.addObserver(obs)
        onDispose { lifecycle.removeObserver(obs) }
    }
    return returns
}

/** Asks for a permission, then calls [onAnswer]. */
@Composable
fun rememberAsk(onAnswer: () -> Unit): (String) -> Unit {
    val context = LocalContext.current
    // After two refusals Android stops asking and answers "no" at once. The app's own settings page is the only way left then.
    var asking by remember { mutableStateOf("") }
    var askedAt by remember { mutableLongStateOf(0L) }
    fun answered(ok: Boolean) {
        onAnswer()
        val silent = SystemClock.elapsedRealtime() - askedAt < 500 && (context as? Activity)?.shouldShowRequestPermissionRationale(asking) != true
        if (!ok && silent) context.startActivity(appSettings(context))
    }
    val askMany = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { answered(it[asking] == true) }
    val askOne = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { answered(it) }
    return { permission ->
        asking = permission; askedAt = SystemClock.elapsedRealtime()
        if (permission == Manifest.permission.ACCESS_FINE_LOCATION) askMany.launch(arrayOf(permission, Manifest.permission.ACCESS_COARSE_LOCATION))
        else askOne.launch(permission)
    }
}

fun appSettings(c: Context) = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + c.packageName))

@SuppressLint("BatteryLife")
fun batteryIntent(c: Context) = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + c.packageName))

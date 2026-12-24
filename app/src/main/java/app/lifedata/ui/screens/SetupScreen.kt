package app.lifedata.ui.screens

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.lifedata.tracking.TrackingService
import app.lifedata.ui.Allowed
import app.lifedata.ui.Card
import app.lifedata.ui.Ink
import app.lifedata.ui.Quiet
import app.lifedata.ui.ScreenTitle
import app.lifedata.ui.batteryIntent
import app.lifedata.ui.rememberAsk
import app.lifedata.ui.rememberReturns

/**
 * Walks through every switch Android needs for all-day recording. Without these the
 * phone quietly stops the recorder, which is the most common failure for apps like this.
 */
@Composable
fun SetupScreen(onDone: () -> Unit) {
    val context = LocalContext.current
    var answers by remember { mutableIntStateOf(0) }
    val ask = rememberAsk { answers++ }
    val returns = rememberReturns()
    val ok = remember(answers, returns) { Allowed(context) }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
        ScreenTitle("Set up recording", "About a minute, once")
        Step(1, "Location", "So LifeData can see where you are.", ok.location, "Allow") {
            ask(Manifest.permission.ACCESS_FINE_LOCATION)
        }
        Step(2, "Location all the time", "Choose \"Allow all the time\" so recording continues when the app is closed.", ok.background, "Open", enabled = ok.location) {
            ask(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
        }
        Step(3, "Physical activity", "Lets the phone's low-power motion sensor tell us when you start and stop moving, so GPS can stay off while you're still.", ok.activity, "Allow") {
            ask(Manifest.permission.ACTIVITY_RECOGNITION)
        }
        if (Build.VERSION.SDK_INT >= 33) Step(4, "Notifications", "Android requires a small, silent notification while recording.", ok.notifications, "Allow") {
            ask(Manifest.permission.POST_NOTIFICATIONS)
        }
        Step(5, "Battery optimisation", "Lets LifeData keep running. It uses very little battery because GPS is off most of the day.", ok.battery, "Allow") {
            context.startActivity(batteryIntent(context))
        }
        Card(Modifier.padding(top = 12.dp)) {
            Column(Modifier.padding(14.dp)) {
                Text("${Build.MANUFACTURER.replaceFirstChar { it.uppercase() }} phones", color = Ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                Text("Some brands add their own app killers. This page has the exact steps for your phone.", color = Quiet, fontSize = 13.sp)
                OutlinedButton(onClick = {
                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://dontkillmyapp.com/" + Build.MANUFACTURER.lowercase())))
                }, modifier = Modifier.padding(top = 8.dp)) { Text("Open steps for my phone") }
            }
        }
        Button(
            onClick = { TrackingService.start(context); onDone() },
            enabled = ok.location,
            modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(vertical = 16.dp),
        ) { Text(if (ok.location && ok.background && ok.activity && ok.battery) "Start recording" else "Start recording anyway") }
    }
}

@Composable
private fun Step(n: Int, title: String, body: String, done: Boolean, action: String, enabled: Boolean = true, onClick: () -> Unit) {
    Card(Modifier.padding(top = 10.dp)) {
        Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(end = 10.dp)) {
                Text("$n. $title", color = Ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                Text(body, color = Quiet, fontSize = 13.sp)
            }
            if (done) Text("Done", color = Color(0xFF1D6FB8), fontWeight = FontWeight.SemiBold)
            else OutlinedButton(onClick = onClick, enabled = enabled) { Text(action) }
        }
    }
}

package app.lifedata.ui

import android.os.Bundle
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Button
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import app.lifedata.sync.DropboxSync
import app.lifedata.sync.SyncPrefs
import kotlinx.coroutines.launch
import app.lifedata.sync.SyncWorker
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import app.lifedata.ui.screens.DataScreen
import app.lifedata.ui.screens.DrillScreen
import app.lifedata.ui.screens.PlaceScreen
import app.lifedata.ui.screens.SetupScreen
import app.lifedata.ui.screens.TimelineScreen
import app.lifedata.ui.screens.TodayScreen
import app.lifedata.ui.screens.TrendsScreen
import app.lifedata.tracking.TrackingPrefs
import app.lifedata.tracking.TrackingService

class MainActivity : FragmentActivity() {
    private val vm: MainViewModel by viewModels()
    private var unlocked by mutableStateOf(false)
    private var lastPausedMs = 0L

    override fun onResume() {
        super.onResume()
        vm.rollDay()
        hidePreview()
        // If Android stopped the recorder and refused to restart it in the background, start it now.
        if (TrackingPrefs(this).enabled && !TrackingService.running) TrackingService.start(this)
        // Re-lock after 2 minutes in the background.
        if (unlocked && lastPausedMs > 0 && System.currentTimeMillis() - lastPausedMs > 120_000) unlocked = false
        if (!unlocked) askUnlock()
        // Pick up new car trips from the mileage app whenever LifeData is opened.
        val prefs = SyncPrefs(this)
        if (System.currentTimeMillis() - prefs.mileageLastMs > 120_000 && app.lifedata.sync.DropboxSync(this).isConnected) {
            prefs.mileageLastMs = System.currentTimeMillis()
            (application as app.lifedata.LifeDataApp).appScope.launch { runCatching { app.lifedata.sync.MileageLogImport(this@MainActivity.applicationContext).run() } }
        }
    }

    override fun onPause() {
        super.onPause()
        lastPausedMs = System.currentTimeMillis()
    }

    /** With app lock on, the picture of LifeData in the recent apps view is blank, or it would show what the lock hides. */
    fun hidePreview() {
        val hide = SyncPrefs(this).appLock
        // Before Android 13 the only way to blank it also blocks screenshots.
        if (android.os.Build.VERSION.SDK_INT >= 33) setRecentsScreenshotEnabled(!hide)
        else if (hide) window.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
        else window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
    }

    private fun askUnlock() {
        if (!SyncPrefs(this).appLock) { unlocked = true; return }
        val auth = BiometricManager.Authenticators.BIOMETRIC_WEAK or BiometricManager.Authenticators.DEVICE_CREDENTIAL
        if (BiometricManager.from(this).canAuthenticate(auth) != BiometricManager.BIOMETRIC_SUCCESS) { unlocked = true; return }
        val prompt = BiometricPrompt(this, ContextCompat.getMainExecutor(this), object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) { unlocked = true }
        })
        prompt.authenticate(
            BiometricPrompt.PromptInfo.Builder()
                .setTitle("Unlock LifeData")
                .setAllowedAuthenticators(auth)
                .build()
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val firstRun = !TrackingPrefs(this).enabled
        intent?.getStringExtra("visitAction")?.let { vm.visitAction.value = it }
        if (DropboxSync(this).isConnected) SyncWorker.schedule(this)
        setContent {
            MaterialTheme(colorScheme = lifeDataColors()) {
                if (!unlocked) {
                    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("LifeData is locked", style = MaterialTheme.typography.titleMedium)
                        Button(onClick = { askUnlock() }) { Text("Unlock") }
                    }
                } else {
                val nav = rememberNavController()
                val entry by nav.currentBackStackEntryAsState()
                val route = entry?.destination?.route.orEmpty()
                val tabs = listOf(
                    Triple("today", "Today", Icons.Filled.Home),
                    Triple("timeline", "Timeline", Icons.Filled.List),
                    Triple("trends", "Trends", Icons.Filled.DateRange),
                    Triple("insights", "Insights", Icons.Filled.Star),
                    Triple("data", "Your data", Icons.Filled.Settings),
                )
                Scaffold(
                    containerColor = Ground,
                    bottomBar = {
                        if (route != "setup") NavigationBar(containerColor = androidx.compose.ui.graphics.Color.White) {
                            tabs.forEach { (r, label, icon) ->
                                NavigationBarItem(
                                    selected = route.startsWith(r) || (r == "trends" && (route.startsWith("drill") || route == "places")) || (r == "timeline" && route.startsWith("place")),
                                    onClick = { nav.navigate(r) { popUpTo("today"); launchSingleTop = true } },
                                    icon = { Icon(icon, contentDescription = null) },
                                    label = { Text(label) },
                                )
                            }
                        }
                    },
                ) { pad ->
                    NavHost(nav, startDestination = if (firstRun) "setup" else when (intent?.getStringExtra("open")) { "trends" -> "trends"; "timeline" -> "timeline"; else -> "today" }, modifier = Modifier.padding(pad)) {
                        composable("setup") { SetupScreen(onDone = { nav.navigate("today") { popUpTo("setup") { inclusive = true } } }) }
                        composable("today") { TodayScreen(vm, onCategory = { id -> nav.navigate("drill/DAY/${vm.day.value.toEpochDay()}/$id") }, onPlace = { nav.navigate("place/$it") }) }
                        composable("timeline") { TimelineScreen(vm, onPlace = { nav.navigate("place/$it") }, onTrip = { s, e -> nav.navigate("trip/$s/$e") }) }
                        composable(
                            "trip/{start}/{end}",
                            arguments = listOf(navArgument("start") { type = NavType.LongType }, navArgument("end") { type = NavType.LongType }),
                        ) { e ->
                            app.lifedata.ui.screens.TripScreen(vm, e.arguments!!.getLong("start"), e.arguments!!.getLong("end"), onBack = { nav.popBackStack() })
                        }
                        composable("trends") { TrendsScreen(vm, onDrill = { p, d, id -> nav.navigate("drill/$p/$d/$id") }, onPlaces = { nav.navigate("places") }) }
                        composable("places") { app.lifedata.ui.screens.PlacesScreen(vm, onPlace = { nav.navigate("place/$it") }, onDay = { d ->
                            vm.day.value = d
                            nav.navigate("timeline") { popUpTo("today"); launchSingleTop = true }
                        }, onBack = { nav.popBackStack() }) }
                        composable("insights") { app.lifedata.ui.screens.InsightsScreen(vm, onOpenDay = { d, timeline ->
                            vm.day.value = d
                            nav.navigate(if (timeline) "timeline" else "today") { popUpTo("today"); launchSingleTop = true }
                        }, onNeedsALook = { nav.navigate("insights/look") }, onRoute = { f, t -> nav.navigate("insights/route/$f/$t") }) }
                        composable("insights/look") {
                            app.lifedata.ui.screens.NeedsALookScreen(vm, onPlace = { nav.navigate("place/$it") }, onTrip = { s, e -> nav.navigate("trip/$s/$e") }, onBack = { nav.popBackStack() })
                        }
                        composable(
                            "insights/route/{from}/{to}",
                            arguments = listOf(navArgument("from") { type = NavType.LongType }, navArgument("to") { type = NavType.LongType }),
                        ) { e ->
                            app.lifedata.ui.screens.RouteScreen(vm, e.arguments!!.getLong("from"), e.arguments!!.getLong("to"),
                                onTrip = { s, t -> nav.navigate("trip/$s/$t") }, onBack = { nav.popBackStack() })
                        }
                        composable("data") { DataScreen(vm, onSetup = { nav.navigate("setup") }) }
                        composable(
                            "drill/{period}/{day}/{cat}",
                            arguments = listOf(
                                navArgument("period") { type = NavType.StringType },
                                navArgument("day") { type = NavType.LongType },
                                navArgument("cat") { type = NavType.LongType },
                            ),
                        ) { e ->
                            val a = e.arguments!!
                            DrillScreen(
                                vm, a.getString("period")!!, a.getLong("day"), a.getLong("cat"),
                                onGroup = { p, d, id -> nav.navigate("drill/$p/$d/$id") },
                                onPlace = { nav.navigate("place/$it") },
                                onBack = { nav.popBackStack() },
                            )
                        }
                        composable("place/{id}", arguments = listOf(navArgument("id") { type = NavType.LongType })) { e ->
                            PlaceScreen(vm, e.arguments!!.getLong("id"), onBack = { nav.popBackStack() }, onDrawArea = { nav.navigate("area/$it") },
                                onZone = { id, z -> nav.navigate("zone/$id" + (z?.let { "?name=" + android.net.Uri.encode(it) } ?: "")) })
                        }
                        composable("area/{id}", arguments = listOf(navArgument("id") { type = NavType.LongType })) { e ->
                            app.lifedata.ui.screens.AreaScreen(vm, e.arguments!!.getLong("id"), onBack = { nav.popBackStack() })
                        }
                        composable(
                            "zone/{id}?name={name}",
                            arguments = listOf(navArgument("id") { type = NavType.LongType }, navArgument("name") { type = NavType.StringType; nullable = true; defaultValue = null }),
                        ) { e ->
                            app.lifedata.ui.screens.ZoneScreen(vm, e.arguments!!.getLong("id"), e.arguments!!.getString("name"), onBack = { nav.popBackStack() })
                        }
                    }
                }
                }
            }
        }
    }
}

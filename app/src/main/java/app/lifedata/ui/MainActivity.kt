package app.lifedata.ui

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Button
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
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
    private var sleepLookedMs = 0L

    override fun onResume() {
        super.onResume()
        vm.rollDay()
        hidePreview()
        // If Android stopped the recorder and refused to restart it in the background, start it now.
        // The same start ends a pause that the phone slept through the end of.
        TrackingPrefs(this).let { if (it.enabled && (!TrackingService.running || it.pausedUntilMs > 0 && !it.paused)) TrackingService.start(this) }
        // Re-lock after 2 minutes in the background.
        if (vm.leftAtMs > 0 && SystemClock.elapsedRealtime() - vm.leftAtMs > 120_000) vm.unlocked.value = false
        if (!vm.unlocked.value) askUnlock()
        if (System.currentTimeMillis() - sleepLookedMs > 600_000) { sleepLookedMs = System.currentTimeMillis(); vm.syncSleep(); vm.syncEarly() }
        // Pick up new car trips from the mileage app whenever LifeData is opened.
        val prefs = SyncPrefs(this)
        if (System.currentTimeMillis() - prefs.mileageLastMs > 120_000 && app.lifedata.sync.DropboxSync(this).isConnected) {
            prefs.mileageLastMs = System.currentTimeMillis()
            (application as app.lifedata.LifeDataApp).appScope.launch { runCatching { app.lifedata.sync.MileageLogImport(this@MainActivity.applicationContext).run() } }
        }
    }

    override fun onPause() {
        super.onPause()
        vm.leftAtMs = SystemClock.elapsedRealtime()
    }

    /** With app lock on, the picture of LifeData in the recent apps view is blank, or it would show what the lock hides. */
    fun hidePreview() {
        val hide = SyncPrefs(this).appLock
        // Before Android 13 the only way to blank it also blocks screenshots.
        if (android.os.Build.VERSION.SDK_INT >= 33) setRecentsScreenshotEnabled(!hide)
        else if (hide) window.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
        else window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
    }

    /** Opened from a widget or a notification while already running. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        takeRequest(intent)
    }

    private fun takeRequest(intent: Intent?) {
        intent?.getStringExtra(OPEN)?.let { vm.asked.value = MainViewModel.Asked(it, intent.getStringExtra(VISIT_ACTION)) }
    }

    private fun askUnlock() {
        if (!SyncPrefs(this).appLock) { vm.unlock(); return }
        val auth = BiometricManager.Authenticators.BIOMETRIC_WEAK or BiometricManager.Authenticators.DEVICE_CREDENTIAL
        if (BiometricManager.from(this).canAuthenticate(auth) != BiometricManager.BIOMETRIC_SUCCESS) { vm.unlock(); return }
        val prompt = BiometricPrompt(this, ContextCompat.getMainExecutor(this), object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) { vm.unlock() }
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
        // Android starts this again whenever the phone goes dark or light.
        Looks.load(this)
        // Turning the phone starts this again with the same request, which was already answered.
        if (savedInstanceState == null) takeRequest(intent)
        val firstRun = !TrackingPrefs(this).everStarted
        if (DropboxSync(this).isConnected) SyncWorker.schedule(this)
        setContent {
            val dark = Looks.dark
            LaunchedEffect(dark) { Looks.dress(this@MainActivity) }
            MaterialTheme(colorScheme = lifeDataColors()) {
                val unlocked by vm.unlocked.collectAsState()
                val started by vm.everUnlocked.collectAsState()
                if (!started) LockScreen()
                else {
                // Locked again after a while away. What you were doing stays put underneath, out of sight.
                if (!unlocked) Dialog(onDismissRequest = { moveTaskToBack(true) },
                    properties = DialogProperties(dismissOnClickOutside = false, usePlatformDefaultWidth = false)) { LockScreen() }
                val nav = rememberNavController()
                val snackbar = remember { SnackbarHostState() }
                val problem by vm.problem.collectAsState()
                LaunchedEffect(problem) { problem?.let { snackbar.showSnackbar(it, withDismissAction = true, duration = SnackbarDuration.Long); vm.problem.value = null } }
                val start = rememberSaveable { if (firstRun) "setup" else "today" }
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
                    modifier = Modifier.drawWithContent { if (unlocked) drawContent() },
                    containerColor = Ground, contentColor = Ink,
                    snackbarHost = { SnackbarHost(snackbar) },
                    bottomBar = {
                        if (route != "setup") NavigationBar(containerColor = Paper) {
                            tabs.forEach { (r, label, icon) ->
                                NavigationBarItem(
                                    selected = route.startsWith(r) || (r == "trends" && (route.startsWith("drill") || route == "places")) || (r == "timeline" && (route.startsWith("place") || route.startsWith("journey"))),
                                    onClick = { nav.navigate(r) { popUpTo("today"); launchSingleTop = true } },
                                    icon = { Icon(icon, contentDescription = null) },
                                    label = { Text(label) },
                                )
                            }
                        }
                    },
                ) { pad ->
                    NavHost(nav, startDestination = start, modifier = Modifier.padding(pad)) {
                        composable("setup") { SetupScreen(onDone = { nav.navigate("today") { popUpTo("setup") { inclusive = true } } }) }
                        composable("today") { TodayScreen(vm, onCategory = { id -> nav.navigate("drill/DAY/${vm.day.value.toEpochDay()}/$id") }, onPlace = { nav.navigate("place/$it") }, onActivity = { d, a -> nav.navigate("activities/DAY/${d.toEpochDay()}/${android.net.Uri.encode(a)}") }) }
                        composable("timeline") { TimelineScreen(vm, onPlace = { nav.navigate("place/$it") }, onTrip = { s, e -> nav.navigate("trip/$s/$e") }, onJourney = { nav.navigate("journey/$it") }) }
                        composable("journey/{start}", arguments = listOf(navArgument("start") { type = NavType.LongType })) { e ->
                            app.lifedata.ui.screens.JourneyScreen(vm, e.arguments!!.getLong("start"), onTrip = { s, t -> nav.navigate("trip/$s/$t") }, onBack = { nav.popBackStack() })
                        }
                        composable(
                            "trip/{start}/{end}",
                            arguments = listOf(navArgument("start") { type = NavType.LongType }, navArgument("end") { type = NavType.LongType }),
                        ) { e ->
                            app.lifedata.ui.screens.TripScreen(vm, e.arguments!!.getLong("start"), e.arguments!!.getLong("end"), onBack = { nav.popBackStack() })
                        }
                        composable("trends") { TrendsScreen(vm, onDrill = { p, d, id -> nav.navigate("drill/$p/$d/$id") }, onPlaces = { nav.navigate("places") }, onGroup = { nav.navigate("data/group/$it") }, onTags = { nav.navigate("trends/tags") }, onActivity = { p, d, a -> nav.navigate("activities/$p/$d/${android.net.Uri.encode(a)}") }) }
                        composable("activities/{period}/{day}/{activity}", arguments = listOf(navArgument("day") { type = NavType.LongType })) { e ->
                            app.lifedata.ui.screens.ActivitiesScreen(vm, app.lifedata.core.Period.valueOf(e.arguments!!.getString("period")!!), e.arguments!!.getLong("day"), e.arguments!!.getString("activity").orEmpty(), onBack = { nav.popBackStack() })
                        }
                        composable("trends/tags") { app.lifedata.ui.screens.TagsScreen(vm, onPlace = { nav.navigate("place/$it") }, onBack = { nav.popBackStack() }) }
                        composable("places") { app.lifedata.ui.screens.PlacesScreen(vm, onPlace = { nav.navigate("place/$it") }, onDay = { d ->
                            vm.day.value = d
                            nav.navigate("timeline") { popUpTo("today"); launchSingleTop = true }
                        }, onBack = { nav.popBackStack() }) }
                        composable("insights") { app.lifedata.ui.screens.InsightsScreen(vm, onOpenDay = { d, timeline ->
                            vm.day.value = d
                            nav.navigate(if (timeline) "timeline" else "today") { popUpTo("today"); launchSingleTop = true }
                        }, onNeedsALook = { nav.navigate("insights/look") }, onRoute = { f, t -> nav.navigate("insights/route/$f/$t") }, onAway = { nav.navigate("insights/away/$it") }, onMonth = { nav.navigate("insights/month/$it") }) }
                        composable("insights/month/{month}", arguments = listOf(navArgument("month") { type = NavType.StringType })) { e ->
                            app.lifedata.ui.screens.RecapScreen(vm, java.time.YearMonth.parse(e.arguments!!.getString("month")),
                                onPlace = { nav.navigate("place/$it") }, onTrip = { s, t -> nav.navigate("trip/$s/$t") }, onBack = { nav.popBackStack() })
                        }
                        composable("insights/away/{moment}", arguments = listOf(navArgument("moment") { type = NavType.LongType })) { e ->
                            app.lifedata.ui.screens.AwayScreen(vm, e.arguments!!.getLong("moment"), onDay = { d ->
                                vm.day.value = d
                                nav.navigate("today") { popUpTo("today"); launchSingleTop = true }
                            }, onBack = { nav.popBackStack() })
                        }
                        composable("insights/look") {
                            app.lifedata.ui.screens.NeedsALookScreen(vm, onPlace = { nav.navigate("place/$it") }, onTrip = { s, e -> nav.navigate("trip/$s/$e") }, onBack = { nav.popBackStack() })
                        }
                        composable(
                            "insights/route/{from}/{to}",
                            arguments = listOf(navArgument("from") { type = NavType.LongType }, navArgument("to") { type = NavType.LongType }),
                        ) { e ->
                            app.lifedata.ui.screens.RouteScreen(vm, e.arguments!!.getLong("from"), e.arguments!!.getLong("to"),
                                onTrip = { s, t -> nav.navigate("trip/$s/$t") }, onJourney = { nav.navigate("journey/$it") }, onBack = { nav.popBackStack() })
                        }
                        composable("data") { DataScreen(vm, onSetup = { nav.navigate("setup") }, onHealth = { nav.navigate("data/health") }, onGroups = { nav.navigate("data/groups") }, onFeed = { nav.navigate("data/feed") }, onChanges = { nav.navigate("data/changes") }, onHomeWork = { nav.navigate("data/homework") }) }
                        composable("data/homework") { app.lifedata.ui.screens.HomeWorkScreen(vm, onBack = { nav.popBackStack() }) }
                        composable("data/changes") { app.lifedata.ui.screens.ChangesScreen(vm, onBack = { nav.popBackStack() }) }
                        composable("data/groups") { app.lifedata.ui.screens.GroupsScreen(vm, onGroup = { nav.navigate("data/group/$it") }, onBack = { nav.popBackStack() }) }
                        composable("data/group/{id}", arguments = listOf(navArgument("id") { type = NavType.LongType })) { e ->
                            val id = e.arguments!!.getLong("id")
                            app.lifedata.ui.screens.GroupScreen(vm, id, onGroup = { nav.navigate("data/group/$it") }, onPlace = { nav.navigate("place/$it") },
                                onAddPlaces = { nav.navigate("data/group/$id/add") }, onBack = { nav.popBackStack() })
                        }
                        composable("data/group/{id}/add", arguments = listOf(navArgument("id") { type = NavType.LongType })) { e ->
                            app.lifedata.ui.screens.AddPlacesScreen(vm, e.arguments!!.getLong("id"), onDone = { nav.popBackStack() })
                        }
                        composable("data/feed") { app.lifedata.ui.screens.FeedScreen(vm, onBack = { nav.popBackStack() }) }
                        composable("data/health") {
                            app.lifedata.ui.screens.HealthScreen(vm, onDay = { d ->
                                vm.day.value = d
                                nav.navigate("timeline") { popUpTo("today"); launchSingleTop = true }
                            }, onBack = { nav.popBackStack() })
                        }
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
                                onEdit = { nav.navigate("data/group/${a.getLong("cat")}") },
                                onBack = { nav.popBackStack() },
                            )
                        }
                        composable("place/{id}", arguments = listOf(navArgument("id") { type = NavType.LongType })) { e ->
                            PlaceScreen(vm, e.arguments!!.getLong("id"), onBack = { nav.popBackStack() }, onDrawArea = { nav.navigate("area/$it") },
                                onZone = { id, z -> nav.navigate("zone/$id" + (z?.let { "?name=" + android.net.Uri.encode(it) } ?: "")) }, onTimesheet = { nav.navigate("place/${e.arguments!!.getLong("id")}/timesheet") })
                        }
                        composable("place/{id}/timesheet", arguments = listOf(navArgument("id") { type = NavType.LongType })) { e ->
                            val id = e.arguments!!.getLong("id")
                            app.lifedata.ui.screens.TimesheetScreen(vm, id, onZone = { nav.navigate("zone/$id") }, onBack = { nav.popBackStack() })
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
                    val asked by vm.asked.collectAsState()
                    LaunchedEffect(asked, unlocked) {
                        val a = asked ?: return@LaunchedEffect
                        if (!unlocked) return@LaunchedEffect
                        vm.asked.value = null
                        if (nav.currentDestination?.route == "setup") return@LaunchedEffect
                        vm.day.value = java.time.LocalDate.now()
                        nav.navigate(if (a.screen in setOf("trends", "timeline", "data") || a.screen.startsWith("insights/month/")) a.screen else "today") { popUpTo("today"); launchSingleTop = true }
                        vm.visitAction.value = a.visitAction
                    }
                }
                }
            }
        }
    }

    @Composable
    private fun LockScreen() = Surface(Modifier.fillMaxSize(), color = Ground) {
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
            Text("LifeData is locked", style = MaterialTheme.typography.titleMedium)
            Button(onClick = { askUnlock() }) { Text("Unlock") }
        }
    }

    companion object {
        private const val OPEN = "open"
        private const val VISIT_ACTION = "visitAction"

        /** Opens the app at [screen], in place of whatever it was showing. [visitAction] starts a change to the visit you're on. */
        fun intent(context: Context, screen: String? = null, visitAction: String? = null): Intent = Intent(context, MainActivity::class.java)
            .putExtra(OPEN, screen).putExtra(VISIT_ACTION, visitAction)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
    }
}

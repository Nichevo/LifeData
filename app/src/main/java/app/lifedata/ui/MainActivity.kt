package app.lifedata.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.Settings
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

class MainActivity : ComponentActivity() {
    private val vm: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val firstRun = !TrackingPrefs(this).enabled
        setContent {
            MaterialTheme(colorScheme = lifeDataColors()) {
                val nav = rememberNavController()
                val entry by nav.currentBackStackEntryAsState()
                val route = entry?.destination?.route.orEmpty()
                val tabs = listOf(
                    Triple("today", "Today", Icons.Filled.Home),
                    Triple("timeline", "Timeline", Icons.Filled.List),
                    Triple("trends", "Trends", Icons.Filled.DateRange),
                    Triple("data", "Your data", Icons.Filled.Settings),
                )
                Scaffold(
                    containerColor = Ground,
                    bottomBar = {
                        if (route != "setup") NavigationBar(containerColor = androidx.compose.ui.graphics.Color.White) {
                            tabs.forEach { (r, label, icon) ->
                                NavigationBarItem(
                                    selected = route.startsWith(r) || (r == "trends" && route.startsWith("drill")) || (r == "timeline" && route.startsWith("place")),
                                    onClick = { nav.navigate(r) { popUpTo("today"); launchSingleTop = true } },
                                    icon = { Icon(icon, contentDescription = null) },
                                    label = { Text(label) },
                                )
                            }
                        }
                    },
                ) { pad ->
                    NavHost(nav, startDestination = if (firstRun) "setup" else "today", modifier = Modifier.padding(pad)) {
                        composable("setup") { SetupScreen(onDone = { nav.navigate("today") { popUpTo("setup") { inclusive = true } } }) }
                        composable("today") { TodayScreen(vm, onCategory = { id -> nav.navigate("drill/DAY/${vm.day.value.toEpochDay()}/$id") }, onPlace = { nav.navigate("place/$it") }) }
                        composable("timeline") { TimelineScreen(vm, onPlace = { nav.navigate("place/$it") }) }
                        composable("trends") { TrendsScreen(vm, onDrill = { p, d, id -> nav.navigate("drill/$p/$d/$id") }) }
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
                            PlaceScreen(vm, e.arguments!!.getLong("id"), onBack = { nav.popBackStack() })
                        }
                    }
                }
            }
        }
    }
}

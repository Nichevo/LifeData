package app.lifedata.ui

import android.app.Activity
import android.content.Context
import android.content.res.Configuration
import android.graphics.drawable.ColorDrawable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.core.view.WindowCompat

enum class Look(val label: String) { PHONE("Follow my phone"), LIGHT("Light"), DARK("Dark") }

/** Whether LifeData is light or dark. Anything drawn with these colours changes with it by itself. */
object Looks {
    var choice by mutableStateOf(Look.PHONE)
        private set
    private var phoneDark by mutableStateOf(false)

    val dark: Boolean get() = when (choice) { Look.PHONE -> phoneDark; Look.LIGHT -> false; Look.DARK -> true }

    private fun prefs(context: Context) = context.getSharedPreferences("look", Context.MODE_PRIVATE)

    /** Reads your choice and what the phone is set to now. Returns true if that changes how LifeData looks. */
    fun load(context: Context, config: Configuration = context.resources.configuration): Boolean {
        val before = dark
        choice = Look.entries.firstOrNull { it.name == prefs(context).getString("choice", null) } ?: Look.PHONE
        phoneDark = config.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        return dark != before
    }

    fun choose(context: Context, look: Look) { prefs(context).edit().putString("choice", look.name).apply(); choice = look }

    /** The parts around the app that Android draws: behind it as it opens, and the icons in the status bar. */
    fun dress(activity: Activity) {
        val w = activity.window
        w.setBackgroundDrawable(ColorDrawable(Ground.toArgb()))
        @Suppress("DEPRECATION") // Does nothing from Android 15, where the background shows through.
        w.statusBarColor = Ground.toArgb()
        WindowCompat.getInsetsController(w, w.decorView).apply { isAppearanceLightStatusBars = !dark; isAppearanceLightNavigationBars = !dark }
    }
}

/** One colour for light and another for dark. */
fun tone(light: Long, dark: Long): Color = Color((if (Looks.dark) dark else light).toInt())

val Ink: Color get() = tone(0xFF1A1A1A, 0xFFECEDEF)
val Quiet: Color get() = tone(0xFF5F6368, 0xFFA3A8B0)
/** Between the two, for lines about getting from place to place. */
val Soft: Color get() = tone(0xFF4A4F55, 0xFFC0C4CA)
val Line: Color get() = tone(0xFFE6E6E2, 0xFF2F3238)
val Ground: Color get() = tone(0xFFF7F7F5, 0xFF111216)
val Paper: Color get() = tone(0xFFFFFFFF, 0xFF1D1F24)
/** A row set back from the rest of its card. */
val Inset: Color get() = tone(0xFFFAFAF8, 0xFF191B1F)
/** What's picked, or an example, on a card. */
val Tint: Color get() = tone(0xFFF1F1EC, 0xFF2A2D33)
/** The empty part of a bar. */
val Track: Color get() = tone(0xFFEDEDEA, 0xFF33373D)
val Accent: Color get() = tone(0xFF3B6FD8, 0xFF9DBBFF)
val Danger: Color get() = tone(0xFFB3261E, 0xFFFF9B92)
/** Up on last time, and down. Neither is good or bad. */
val More: Color get() = tone(0xFF1D6FB8, 0xFF82BDF5)
val Less: Color get() = tone(0xFFB5531A, 0xFFF2A67A)
val Good: Color get() = tone(0xFF1E7B44, 0xFF74D29A)

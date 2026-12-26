package dev.ondt.zulix.ui.theme

import android.content.res.Resources
import androidx.annotation.StringRes
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.ColorScheme
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first

/** The theme that [text] asks for if all of it is a command for that. The web app has them too (zcommand.ts process), but not /auto. */
fun themeCommand(text: String): ColorScheme? = when (text.trim()) {
    "/dark", "/night" -> ColorScheme.DARK
    "/light", "/day" -> ColorScheme.LIGHT
    "/auto" -> ColorScheme.AUTOMATIC
    else -> null
}

/** What to say after a command for a theme. */
class ThemeAnswer(@StringRes private val text: Int, private val endsAutomatic: Boolean = false) {
    fun text(resources: Resources): String =
        resources.getString(text).let { if (endsAutomatic) resources.getString(R.string.theme_way_back, it) else it }
}

/**
 * Does what a command for [theme] says, where it shows: on this phone, or with [ThemeChoice.DESKTOP] in the account, whose own
 * theme is [account] if that's known, by [change]. The server's own commands can't be used for it, as they don't know /auto.
 */
suspend fun ThemeChoices.runCommand(
    theme: ColorScheme,
    account: ColorScheme?,
    tell: (ThemeAnswer) -> Unit = {},
    change: suspend () -> Unit,
) {
    val choice = chosen.filterNotNull().first()
    val isOfAccount = choice == ThemeChoice.DESKTOP
    val before = if (isOfAccount) account else choice.scheme(ColorScheme.AUTOMATIC)
    val answer = when {
        theme != before -> when (theme) {
            ColorScheme.DARK -> if (isOfAccount) R.string.theme_dark else R.string.theme_dark_here
            ColorScheme.LIGHT -> if (isOfAccount) R.string.theme_light else R.string.theme_light_here
            ColorScheme.AUTOMATIC -> if (isOfAccount) R.string.theme_automatic else R.string.theme_automatic_here
        }

        else -> when (theme) {
            ColorScheme.DARK -> R.string.theme_still_dark
            ColorScheme.LIGHT -> R.string.theme_still_light
            ColorScheme.AUTOMATIC -> if (isOfAccount) R.string.theme_still_automatic else R.string.theme_still_automatic_here
        }
    }
    tell(ThemeAnswer(answer, endsAutomatic = theme != before && before == ColorScheme.AUTOMATIC))
    if (theme == before) return
    if (isOfAccount) {
        change()
    } else {
        choose(
            when (theme) {
                ColorScheme.DARK -> ThemeChoice.DARK
                ColorScheme.LIGHT -> ThemeChoice.LIGHT
                ColorScheme.AUTOMATIC -> ThemeChoice.PHONE
            },
        )
    }
}

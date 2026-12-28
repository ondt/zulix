package dev.ondt.zulix.ui.settings

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import com.nulabinc.zxcvbn.Zxcvbn
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.AccountRules
import dev.ondt.zulix.ui.theme.ZulixTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.ln

/** How hard [password] is to guess, as zxcvbn, which the server and the web app use too, estimates it. */
class PasswordStrength(
    val password: String,
    /** Whether the server takes it. */
    val isAccepted: Boolean,
    /** How much of the bar it fills. */
    val share: Float,
    /** What makes it weak, if zxcvbn knows and it isn't long. */
    val warning: String?,
)

/** Reads its word lists at the first use, which takes a moment. */
private val zxcvbn by lazy(::Zxcvbn)

private val measuring = Mutex()

/** Of [password] once it's worked out, and of the one before until then. */
@Composable
fun rememberStrength(password: String, rules: AccountRules): State<PasswordStrength?> =
    produceState<PasswordStrength?>(null, password, rules) {
        value = if (password.isEmpty()) null else withContext(Dispatchers.Default) { measuring.withLock { strengthOf(password, rules) } }
    }

/** By the rules of the web app's password_quality.ts. */
private fun strengthOf(password: String, rules: AccountRules): PasswordStrength {
    // What's longer than that isn't accepted anyway, and would take long.
    val result = zxcvbn.measure(password.take(MEASURED))
    val isAccepted = password.length in rules.minPasswordLength..rules.maxPasswordLength && result.guesses >= rules.minPasswordGuesses
    val filled = minOf(1.0, ln(1 + result.crackTimeSeconds.offlineSlowHashing1e4perSecond) / 22)
    val share = if (isAccepted) filled else minOf(filled, 0.33)
    // The library would otherwise take the system's language, if it has it.
    val warning = result.feedback.getWarning(Locale.ROOT)?.takeIf { it.length in 1..LONGEST_WARNING }
    return PasswordStrength(password, isAccepted, (0.1 + 0.9 * share).toFloat(), warning)
}

/** Empty without a password. What it says by color has to stand in words below it. */
@Composable
fun StrengthBar(strength: PasswordStrength?, modifier: Modifier = Modifier) {
    val share by animateFloatAsState(strength?.share ?: 0f, MaterialTheme.motionScheme.defaultEffectsSpec())
    val label = stringResource(R.string.login_password_strength)
    val state = strength?.let { stringResource(if (it.isAccepted) R.string.login_password_accepted else R.string.login_password_weak) }
    val colors = ZulixTheme.colors
    LinearProgressIndicator(
        { share },
        modifier.fillMaxWidth().semantics {
            contentDescription = label
            if (state != null) stateDescription = state
        },
        color = when (strength?.isAccepted) {
            true -> colors.strongPassword
            false -> MaterialTheme.colorScheme.error
            null -> colors.strengthTrack
        },
        // Material's is violet, which would look like a second value beside these.
        trackColor = colors.strengthTrack,
        // It marks where progress ends, and this isn't progress.
        drawStopIndicator = {},
    )
}

private const val MEASURED = 100

/** For the two lines there are. Only the one about repeats like "abcabcabc" is longer. */
private const val LONGEST_WARNING = 60

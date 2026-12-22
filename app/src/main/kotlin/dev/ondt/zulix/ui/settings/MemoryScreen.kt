package dev.ondt.zulix.ui.settings

import android.content.Context
import android.os.Debug
import android.text.format.Formatter
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import coil3.SingletonImageLoader
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.ondt.zulix.R
import dev.ondt.zulix.ui.theme.ZulixTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject
import kotlin.time.Duration.Companion.seconds

/** In bytes. The parts add up to [total], as Android counts them (PSS: what's shared with other apps counts in part). */
data class MemoryUsage(
    val total: Long,
    val java: Long,
    val native: Long,
    val graphics: Long,
    val code: Long,
    /** Pictures Coil keeps decoded, which are in the numbers above already. */
    val pictures: Long,
    val picturesLimit: Long,
    val javaLimit: Long,
) {
    val rest get() = (total - java - native - graphics - code).coerceAtLeast(0)
}

@HiltViewModel
class MemoryViewModel @Inject constructor(@param:ApplicationContext private val context: Context) : ViewModel() {
    /** Measured again and again while someone looks. */
    val usage: StateFlow<MemoryUsage?> = flow {
        while (true) {
            emit(measure())
            delay(PACE)
        }
    }.flowOn(Dispatchers.IO).stateIn(viewModelScope, SharingStarted.WhileSubscribed(), null)

    private fun measure(): MemoryUsage {
        // Not ActivityManager's, which answers with old numbers when asked often.
        val info = Debug.MemoryInfo().also(Debug::getMemoryInfo)
        fun stat(name: String) = (info.getMemoryStat("summary.$name")?.toLongOrNull() ?: 0) * 1024
        // One cache for all: the emoji's loader shares it.
        val cache = SingletonImageLoader.get(context).memoryCache
        return MemoryUsage(
            total = stat("total-pss"),
            java = stat("java-heap"),
            native = stat("native-heap"),
            graphics = stat("graphics"),
            code = stat("code"),
            pictures = cache?.size ?: 0,
            picturesLimit = cache?.maxSize ?: 0,
            javaLimit = Runtime.getRuntime().maxMemory(),
        )
    }

    private companion object {
        val PACE = 2.seconds
    }
}

/** From Debug: the memory Zulix uses now. */
@Composable
fun MemoryScreen(onBack: () -> Unit, viewModel: MemoryViewModel = hiltViewModel()) {
    val usage by viewModel.usage.collectAsStateWithLifecycle()
    MemoryContent(usage, onBack)
}

@Composable
fun MemoryContent(usage: MemoryUsage?, onBack: () -> Unit) = SettingsPage(stringResource(R.string.memory), onBack) {
    val context = LocalContext.current
    fun size(bytes: Long) = Formatter.formatShortFileSize(context, bytes)
    Section {
        Column(Modifier.semantics(mergeDescendants = true) {}) {
            Text(stringResource(R.string.memory_total), color = ZulixTheme.colors.textMuted)
            Text(
                usage?.let { size(it.total) } ?: stringResource(R.string.storage_counting),
                style = MaterialTheme.typography.headlineMedium,
            )
        }
        Muted(stringResource(R.string.memory_total_note))
    }
    if (usage == null) return@SettingsPage
    SectionDivider()
    Section {
        SizeRow(stringResource(R.string.memory_java), size(usage.java), stringResource(R.string.memory_java_note, size(usage.javaLimit)))
        SizeRow(stringResource(R.string.memory_native), size(usage.native), stringResource(R.string.memory_native_note))
        SizeRow(stringResource(R.string.memory_graphics), size(usage.graphics), stringResource(R.string.memory_graphics_note))
        SizeRow(stringResource(R.string.memory_code), size(usage.code), stringResource(R.string.memory_code_note))
        SizeRow(stringResource(R.string.memory_rest), size(usage.rest), stringResource(R.string.memory_rest_note))
    }
    SectionDivider()
    Section {
        SizeRow(
            stringResource(R.string.memory_pictures),
            size(usage.pictures),
            stringResource(R.string.memory_pictures_note, size(usage.picturesLimit)),
        )
    }
}

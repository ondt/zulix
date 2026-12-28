package dev.ondt.zulix.ui.statistics

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.scopes.ActivityRetainedScoped
import dev.ondt.zulix.core.api.ZulipException
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.core.statistics.ApiChart
import dev.ondt.zulix.core.statistics.ChartName
import dev.ondt.zulix.core.statistics.Statistics
import dev.ondt.zulix.core.statistics.statisticsOf
import dev.ondt.zulix.data.SavedAccounts
import dev.ondt.zulix.data.ShownLogin
import dev.ondt.zulix.data.replaceWith
import dev.ondt.zulix.ui.components.ServerContent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException
import java.time.ZoneId
import javax.inject.Inject

/** The statistics last shown, by account, for the first frame when the page opens again. */
@ActivityRetainedScoped
class KnownStatistics @Inject constructor() {
    internal val byAccount = HashMap<String, Statistics>()
}

@HiltViewModel
class StatisticsViewModel @Inject constructor(shown: ShownLogin, private val known: KnownStatistics, accounts: SavedAccounts) :
    ViewModel() {
    private val login = shown.get()
    private val session = login.session
    private val key = login.account.key.id
    private val file = accounts.statistics(login.account)
    val realm: StateFlow<RealmState?> = session.state

    /** Null for the moment it takes to read what's saved. */
    var statistics by mutableStateOf(known.byAccount[key]?.let(::contentFrom))
        private set

    init {
        if (statistics == null) {
            viewModelScope.launch { statistics = contentFrom(withContext(Dispatchers.IO) { file.readStatistics() }) }
        }
    }

    private fun contentFrom(saved: Statistics?) = ServerContent(viewModelScope, session.status, saved) {
        fetch().also { fetched ->
            known.byAccount[key] = fetched
            withContext(Dispatchers.IO) { file.save(fetched) }
        }
    }

    private suspend fun fetch(): Statistics = coroutineScope {
        val space = async {
            try {
                session.api.attachments().spaceUsed
            } catch (_: ZulipException) {
                null
            } catch (_: IOException) {
                null
            }
        }
        // The server may have data for some of them only.
        val refusals = ArrayList<ZulipException>()
        val charts = HashMap<ChartName, ApiChart>()
        ChartName.entries.map { name ->
            async {
                try {
                    name to session.api.chart(name)
                } catch (e: ZulipException) {
                    if (e.httpStatus != BAD_REQUEST) throw e
                    refusals += e
                    null
                }
            }
        }.awaitAll().filterNotNull().toMap(charts)
        if (charts.isEmpty()) throw refusals.first()
        val used = space.await()
        withContext(Dispatchers.Default) { statisticsOf(charts, used, ZoneId.systemDefault()) }
    }
}

private const val BAD_REQUEST = 400

private fun File.readStatistics(): Statistics? = try {
    Json.decodeFromString<Statistics>(readText())
} catch (_: IOException) {
    null
} catch (_: SerializationException) {
    null // by another version of the app
}

private fun File.save(statistics: Statistics) {
    try {
        replaceWith(Json.encodeToString(statistics))
    } catch (_: IOException) {
        // They're only fetched again next time.
    }
}

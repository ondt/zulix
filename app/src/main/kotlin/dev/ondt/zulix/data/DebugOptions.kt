package dev.ondt.zulix.data

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.preferencesDataStoreFile
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

/** What Settings turns on under Debug, all off at first. Kept on this phone. */
@Singleton
class DebugOptions @Inject constructor(@ApplicationContext context: Context, @AppScope private val scope: CoroutineScope) {
    private val store = PreferenceDataStoreFactory.create { context.preferencesDataStoreFile("debug") }

    private val _testNotification = MutableStateFlow(false)

    /** Whether the menu of a message can show its notification. */
    val testNotification: StateFlow<Boolean> = _testNotification.asStateFlow()

    init {
        scope.launch {
            val saved = try {
                store.data.first()
            } catch (_: IOException) {
                return@launch // off
            }
            _testNotification.value = saved[TEST_NOTIFICATION] == true
        }
    }

    fun setTestNotification(isOn: Boolean) {
        _testNotification.value = isOn
        scope.launch { store.edit { it[TEST_NOTIFICATION] = _testNotification.value } }
    }

    private companion object {
        val TEST_NOTIFICATION = booleanPreferencesKey("test_notification")
    }
}

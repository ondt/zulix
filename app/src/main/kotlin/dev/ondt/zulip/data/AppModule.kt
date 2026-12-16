package dev.ondt.zulip.data

import android.content.Context
import android.os.Build
import androidx.datastore.core.DataStore
import androidx.datastore.core.DataStoreFactory
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.dataStoreFile
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dev.ondt.zulip.BuildConfig
import dev.ondt.zulip.core.api.ZulipPublicApi
import dev.ondt.zulip.core.api.zulipHttpClient
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import okhttp3.OkHttpClient
import javax.inject.Qualifier
import javax.inject.Singleton

/** Work that should outlive any one screen. */
@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class AppScope

@Module
@InstallIn(SingletonComponent::class)
abstract class AppModule {
    @Binds
    abstract fun cipher(cipher: KeystoreCipher): ByteCipher

    companion object {
        @Provides
        @Singleton
        @AppScope
        fun appScope(): CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

        @Provides
        @Singleton
        fun accountDataStore(
            @ApplicationContext context: Context, cipher: ByteCipher,
        ): DataStore<StoredState> = DataStoreFactory.create(
            serializer = StoredStateSerializer(cipher),
            // Unreadable means logged out, which beats crashing at every start.
            corruptionHandler = ReplaceFileCorruptionHandler { StoredState() },
            produceFile = { context.dataStoreFile("account.bin") })

        @Provides
        @Singleton
        fun okHttpClient() = OkHttpClient()

        @Provides
        @Singleton
        fun httpClient(okHttp: OkHttpClient): HttpClient = zulipHttpClient(
            OkHttp.create { preconfigured = okHttp },
            userAgent = "ZulipCompose/${BuildConfig.VERSION_NAME} (Android ${Build.VERSION.RELEASE})")

        @Provides
        fun publicApi(client: HttpClient) = ZulipPublicApi(client)
    }
}

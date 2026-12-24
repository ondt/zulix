package dev.ondt.zulix.data

import android.content.Context
import android.os.Build
import androidx.datastore.core.DataStore
import androidx.datastore.core.DataStoreFactory
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dev.ondt.zulix.BuildConfig
import dev.ondt.zulix.core.api.GifApi
import dev.ondt.zulix.core.api.ZulipPublicApi
import dev.ondt.zulix.core.api.zulipHttpClient
import dev.ondt.zulix.data.debug.NetworkSimulation
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import okhttp3.Dispatcher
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
        fun accountDataStore(@ApplicationContext context: Context, cipher: ByteCipher): DataStore<StoredState> = DataStoreFactory.create(
            serializer = StoredStateSerializer(cipher),
            // Unreadable means logged out, which beats crashing at every start.
            corruptionHandler = ReplaceFileCorruptionHandler { StoredState() },
            produceFile = { AccountStore.file(context) },
        )

        @Provides
        @Singleton
        fun okHttpClient(simulation: NetworkSimulation): OkHttpClient =
            // Every other client is made from this one, so what's in it applies to all.
            OkHttpClient.Builder().addInterceptor(simulation).build().also { simulation.follow(it.dispatcher) }

        @Provides
        @Singleton
        fun httpClient(okHttp: OkHttpClient, simulation: NetworkSimulation): HttpClient = zulipHttpClient(
            // OkHttp's usual five requests per server can all be taken at startup: the open event
            // request, the history, topic previews and the feeds loading in the background. Then
            // a feed you open would wait for one of them.
            OkHttp.create {
                preconfigured = okHttp.newBuilder().dispatcher(simulation.follow(Dispatcher().apply { maxRequestsPerHost = 12 })).build()
            },
            userAgent = "Zulix/${BuildConfig.VERSION_NAME} (Android ${Build.VERSION.RELEASE})",
        )

        @Provides
        fun publicApi(client: HttpClient) = ZulipPublicApi(client)

        @Provides
        fun gifApi(client: HttpClient) = GifApi(client)
    }
}

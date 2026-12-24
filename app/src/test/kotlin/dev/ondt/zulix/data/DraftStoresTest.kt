package dev.ondt.zulix.data

import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.data.TwoAccounts.acme
import dev.ondt.zulix.data.TwoAccounts.greenhouse
import dev.ondt.zulix.data.TwoAccounts.onCall
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import okhttp3.Credentials
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalCoroutinesApi::class)
class DraftStoresTest {
    @get:Rule val folder = TemporaryFolder()

    /** The same number in every organization. */
    private val lunch = Conversation.Topic(7, "lunch")

    private fun world(vararg accounts: Account, test: suspend TestScope.(SessionsWorld) -> Unit) = runTest {
        val world = SessionsWorld(this, folder.root, *accounts)
        runCurrent()
        test(world)
    }

    private suspend fun SessionsWorld.drafts(account: Account) = sessions.use(account.key) { login -> login.drafts.drafts.value.all.map { it.text } }
    private fun SessionsWorld.uploads(account: Account) = servers.getValue(account).requests.count { "tus/" in it.first }

    @Test fun `drafts stay with their account`() = world(acme, greenhouse, onCall) { world ->
        for (account in TwoAccounts.all) world.sessions.use(account.key) { it.drafts.save(null, lunch, "Written in ${account.apiKey}") }
        advanceTimeBy(3.seconds)
        for (account in TwoAccounts.all) assertEquals(listOf("Written in ${account.apiKey}"), world.drafts(account))
    }

    @Test fun `logging out deletes the drafts of that account only`() = world(acme, greenhouse, onCall) { world ->
        for (account in TwoAccounts.all) world.sessions.use(account.key) { it.drafts.save(null, lunch, "Written in ${account.apiKey}") }
        advanceTimeBy(3.seconds)
        world.store.remove(acme.key)
        advanceTimeBy(3.seconds)
        world.store.add(acme)
        assertEquals(emptyList<String>(), world.drafts(acme))
        assertEquals(listOf("Written in greenhouse-key"), world.drafts(greenhouse))
        assertEquals(listOf("Written in oncall-key"), world.drafts(onCall))
    }

    @Test fun `drafts outlive a login that the server ended`() = world(acme, greenhouse) { world ->
        world.sessions.use(acme.key) { it.drafts.save(null, lunch, "Soup for all") }
        advanceTimeBy(3.seconds)
        world.store.end(acme)
        advanceTimeBy(3.seconds)
        world.store.add(acme.copy(apiKey = "new-key"))
        assertEquals(listOf("Soup for all"), world.drafts(acme))
    }

    @Test fun `an upload goes on to its own server after opening another account`() = world(acme, onCall, greenhouse) { world ->
        val screen = world.show(onCall)
        advanceTimeBy(3.seconds)
        val server = world.servers.getValue(onCall)
        val hold = CompletableDeferred<Unit>().also { server.holdUploads = it }
        val uploads = world.opened.single().drafts.uploads
        val file = uploads.add(listOf(FileSource.Text("plan.txt", "Soup")), limit = 1000).single()
        runCurrent()
        screen.cancel()
        world.show(greenhouse)
        advanceTimeBy(5.seconds)
        assertTrue(file.isUnderWay)
        hold.complete(Unit)
        advanceTimeBy(5.seconds)
        assertEquals(UploadState.Done, file.state)
        assertEquals(2, world.uploads(onCall))
        assertEquals(0, world.uploads(acme) + world.uploads(greenhouse))
        val logins = server.requests.zip(server.logins).filter { "tus/" in it.first.first }.map { it.second }
        assertEquals(setOf<String?>(Credentials.basic(onCall.email, onCall.apiKey)), logins.toSet())
        assertEquals("close oncall-key", world.events.last())
    }

    @Test fun `logging out of one account leaves the uploads of the others`() = world(acme, greenhouse, onCall) { world ->
        world.show(acme)
        advanceTimeBy(3.seconds)
        for (account in TwoAccounts.all) world.servers.getValue(account).holdUploads = CompletableDeferred()
        val files = TwoAccounts.all.associateWith { account ->
            world.sessions.use(account.key) { it.drafts.uploads.add(listOf(FileSource.Text("plan.txt", "Soup")), limit = 1000).single() }!!
        }
        advanceTimeBy(3.seconds)
        world.store.remove(acme.key)
        advanceTimeBy(3.seconds)
        val kept = folder.root.resolve("uploads").list().orEmpty().toSet()
        assertEquals(setOf(files[greenhouse]!!.id, files[onCall]!!.id), kept)
        for (account in listOf(greenhouse, onCall)) world.servers.getValue(account).holdUploads!!.complete(Unit)
        advanceTimeBy(3.seconds)
        assertEquals(listOf(UploadState.Done, UploadState.Done), listOf(greenhouse, onCall).map { files[it]!!.state })
    }
}

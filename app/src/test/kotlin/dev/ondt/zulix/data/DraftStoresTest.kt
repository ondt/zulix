package dev.ondt.zulix.data

import dev.ondt.zulix.core.FakeServer
import dev.ondt.zulix.core.content.MessageContent
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.Message
import dev.ondt.zulix.data.TwoAccounts.acme
import dev.ondt.zulix.data.TwoAccounts.greenhouse
import dev.ondt.zulix.data.TwoAccounts.onCall
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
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
import java.time.Instant
import kotlin.time.Duration.Companion.milliseconds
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

    @Test fun `if the app ends right after logging out, the next start deletes that account's drafts and uploads`() = world(acme, greenhouse) { world ->
        for (account in listOf(acme, greenhouse)) {
            world.servers.getValue(account).holdUploads = CompletableDeferred()
            world.sessions.use(account.key) {
                val file = it.drafts.uploads.add(listOf(FileSource.Text("plan.txt", "Soup")), limit = 1000).single()
                it.drafts.save(null, lunch, "Written in ${account.apiKey} [Uploading plan.txt…](#upload-${file.id})")
            }
        }
        advanceTimeBy(3.seconds)
        assertEquals(2, folder.root.resolve("uploads").list()!!.size)
        val next = world.restartedAfter(folder.root) { it.remove(acme.key) }
        advanceTimeBy(3.seconds)
        assertEquals(1, folder.root.resolve("uploads").list()!!.size)
        assertEquals(1, next.drafts(greenhouse)!!.size)
        assertEquals(emptySet<AccountKey>(), next.store.leaving())
        next.store.add(acme)
        assertEquals(emptyList<String>(), next.drafts(acme))
    }

    @Test fun `if the app ends right after a login did, its drafts stay`() = world(acme, greenhouse) { world ->
        world.sessions.use(acme.key) { it.drafts.save(null, lunch, "Soup for all") }
        advanceTimeBy(3.seconds)
        val next = world.restartedAfter(folder.root) { it.end(acme) }
        advanceTimeBy(3.seconds)
        next.store.add(acme.copy(apiKey = "new-key"))
        assertEquals(listOf("Soup for all"), next.drafts(acme))
    }

    @Test fun `what's written while another account takes long to open isn't lost`() = world(acme, greenhouse) { world ->
        val states = ArrayList<SessionState>()
        backgroundScope.launch { world.sessions.open.collect { states += it } }
        val visible = backgroundScope.launch { world.sessions.show(acme.key) }
        advanceTimeBy(3.seconds)
        val screen = states.last() as SessionState.LoggedIn
        world.slow = greenhouse
        world.sessions.open(greenhouse.key)
        visible.cancel()
        advanceTimeBy(2500.milliseconds)
        assertEquals(acme.key, (states.last { it is SessionState.LoggedIn } as SessionState.LoggedIn).account.key)
        screen.drafts.save(null, lunch, "Soup for all")
        screen.session.send("Bread too", lunch)
        advanceTimeBy(10.seconds)
        assertEquals(greenhouse.key, (states.last() as SessionState.LoggedIn).account.key)
        assertEquals(1, world.servers.getValue(acme).requests.count { it.first == "POST messages" })
        assertEquals("close acme-key", world.events.last())
        assertEquals(listOf("Soup for all"), world.drafts(acme))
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

    /** Has someone start to edit message 20 in [account], and type [text]. */
    private suspend fun SessionsWorld.edit(account: Account, text: String) = sessions.use(account.key) { login ->
        servers.getValue(account).failures += "GET messages/20" to FakeServer.HttpResponseSpec(200, """{"message":{"content":"Soup"}}""")
        login.session.edits.start(message)
        val edit = login.session.edits.all.first { edits -> edits.any { it.source != null } }.single()
        login.drafts.editText(edit) { emptyMap() }.show(text)
    }

    private suspend fun SessionsWorld.edits(account: Account) = sessions.use(account.key) { login ->
        login.session.edits.all.value.map { edit -> edit.message.id to login.drafts.editText(edit) { emptyMap() }.markdown }
    }

    private val message = Message(
        id = 20, conversation = lunch, senderId = 5, senderName = "Alex", senderAvatarUrl = null, html = "", content = MessageContent(emptyList()),
        sentAt = Instant.EPOCH, flags = emptySet(), isMeMessage = false, isEdited = false,
    )

    @Test fun `an unfinished edit waits until its account is used again`() = world(acme, greenhouse) { world ->
        for (account in listOf(acme, greenhouse)) world.edit(account, "Soup for ${account.apiKey}")
        advanceTimeBy(3.seconds)
        assertEquals(listOf("open acme-key", "close acme-key"), world.events.filter { "acme" in it })
        repeat(2) {
            assertEquals(listOf(20L to "Soup for acme-key"), world.edits(acme))
            advanceTimeBy(3.seconds)
            // No screen shows it this time.
            world.sessions.use(acme.key) { it.drafts.keepEdits(it.session.edits.all.value) }
            advanceTimeBy(3.seconds)
        }
        assertEquals(listOf(20L to "Soup for greenhouse-key"), world.edits(greenhouse))
    }

    @Test fun `an edit's file goes on uploading when its account is used again`() = world(acme, greenhouse) { world ->
        world.edit(acme, "Soup")
        world.sessions.use(acme.key) { login ->
            world.servers.getValue(acme).failures += "POST tus/" to FakeServer.HttpResponseSpec(400, """{"result":"error","msg":"x"}""")
            login.drafts.editText(login.session.edits.all.value.single()) { emptyMap() }.add(listOf(FileSource.Text("plan.txt", "Soup")), 1000)
        }
        advanceTimeBy(60.seconds)
        assertTrue("plan.txt" in world.edits(acme)!!.single().second)
        assertEquals(1, folder.root.resolve("uploads").list()!!.size)
    }

    @Test fun `logging out deletes the unfinished edits of that account only`() = world(acme, greenhouse) { world ->
        for (account in listOf(acme, greenhouse)) world.edit(account, "Soup for ${account.apiKey}")
        advanceTimeBy(3.seconds)
        world.store.remove(acme.key)
        advanceTimeBy(3.seconds)
        world.store.add(acme)
        assertEquals(emptyList<Pair<Long, String>>(), world.edits(acme))
        assertEquals(listOf(20L to "Soup for greenhouse-key"), world.edits(greenhouse))
    }

    @Test fun `an edit being saved is saved after opening another account`() = world(acme, greenhouse) { world ->
        world.edit(acme, "Soup for all")
        val server = world.servers.getValue(acme)
        val hold = CompletableDeferred<Unit>().also { server.holdEdits = it }
        server.failures += "PATCH messages/20" to FakeServer.HttpResponseSpec(200, "{}")
        world.sessions.use(acme.key) { login -> login.session.edits.save(login.session.edits.all.value.single().id, "Soup for all") }
        advanceTimeBy(20.seconds)
        assertEquals(listOf("open acme-key"), world.events)
        hold.complete(Unit)
        advanceTimeBy(20.seconds)
        assertEquals("close acme-key", world.events.last())
        assertEquals(1, server.requests.count { it.first == "PATCH messages/20" })
        assertEquals(emptyList<Pair<Long, String>>(), world.edits(acme))
    }
}

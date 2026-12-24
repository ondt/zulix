package dev.ondt.zulix.data

import dev.ondt.zulix.core.content.resolveRealmUrl
import dev.ondt.zulix.core.content.withLoginOf
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.Credentials
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

/** With real requests to two servers on this machine. */
class UploadAuthTest {
    private val acmeServer = MockWebServer()
    private val greenhouseServer = MockWebServer()
    private val upload = "/user_uploads/2/ab/plan.png"

    private lateinit var acme: Account
    private lateinit var greenhouse: Account
    private lateinit var onCall: Account
    private lateinit var client: OkHttpClient

    @Before fun setUp() {
        for (server in listOf(acmeServer, greenhouseServer)) server.start()
        acme = Account(acmeServer.address(), "alex@example.com", "acme-key", 5)
        greenhouse = Account(greenhouseServer.address(), "alex@example.com", "greenhouse-key", 5)
        onCall = Account(acmeServer.address(), "oncall@example.com", "oncall-key", 6)
        client = clientOf(acme, greenhouse, onCall)
    }

    @After fun tearDown() {
        for (server in listOf(acmeServer, greenhouseServer)) server.close()
    }

    private fun MockWebServer.address() = url("/").toString().trimEnd('/')
    private fun clientOf(vararg accounts: Account) = OkHttpClient.Builder().addInterceptor(UploadAuthInterceptor(accountStore(*accounts))).build()

    private fun addressFor(account: Account, path: String = upload) = withLoginOf(account.realmUrl + path, account.realmUrl, account.userId)

    /** Gets [url], and returns the login that [server] saw with it. */
    private fun loginSeen(url: String, server: MockWebServer, client: OkHttpClient = this.client): String? {
        server.enqueue(MockResponse(body = "picture"))
        client.newCall(Request.Builder().url(url).build()).execute().close()
        val request = server.takeRequest()
        assertEquals(upload, request.target.substringBefore('?'))
        return request.headers["Authorization"]
    }

    private val Account.header get() = Credentials.basic(email, apiKey)

    @Test fun `each address gets the login it names`() {
        assertEquals(acme.header, loginSeen(addressFor(acme), acmeServer))
        assertEquals(greenhouse.header, loginSeen(addressFor(greenhouse), greenhouseServer))
        assertEquals(onCall.header, loginSeen(addressFor(onCall), acmeServer))
    }

    @Test fun `two accounts on one server keep their pictures apart`() = assertNotEquals(addressFor(acme), addressFor(onCall))

    @Test fun `a login that's gone isn't replaced by another`() {
        assertNull(loginSeen(addressFor(onCall), acmeServer, clientOf(acme, greenhouse)))
        assertNull(loginSeen(addressFor(acme), acmeServer, clientOf(greenhouse, onCall)))
        assertNull(loginSeen(addressFor(acme), acmeServer, clientOf(greenhouse, acme.copy(hasEnded = true))))
    }

    @Test fun `an address that names nobody gets none`() = assertNull(loginSeen(acme.realmUrl + upload, acmeServer))

    @Test fun `a message can't have the login sent to another server`() {
        // Its writer may know how addresses name logins.
        val foreign = greenhouse.realmUrl + upload + addressFor(onCall).substringAfter(upload)
        assertEquals(greenhouse.realmUrl + upload, withLoginOf(foreign, acme.realmUrl, acme.userId))
        assertNull(loginSeen(foreign, greenhouseServer))
    }

    @Test fun `a message in one organization can't use the login of another`() {
        val foreign = addressFor(greenhouse)
        val ways = listOf(foreign, foreign.replace("login-of", "login%2Dof"), foreign.replace("login-of", "log\tin-of"), foreign.replace("#", "#\n"))
        for (address in ways) {
            val resolved = resolveRealmUrl(acme.realmUrl, address)
            assertNull(address, loginSeen(resolved, greenhouseServer))
            assertNull(address, loginSeen(withLoginOf(resolved, acme.realmUrl, acme.userId), greenhouseServer))
        }
        // Nor on its own server that of someone else.
        val own = withLoginOf(resolveRealmUrl(acme.realmUrl, "$upload#login-of-${onCall.userId}"), acme.realmUrl, acme.userId)
        assertEquals(acme.header, loginSeen(own, acmeServer))
        // Any other place in a page stays.
        for (page in listOf("https://example.com/page#part", "https://example.com/help#history-of-login-of-users")) {
            assertEquals(page, resolveRealmUrl(acme.realmUrl, page))
        }
    }

    @Test fun `the login doesn't follow a redirect to another server`() {
        acmeServer.enqueue(MockResponse.Builder().code(302).setHeader("Location", greenhouse.realmUrl + upload).build())
        assertNull(loginSeen(addressFor(acme), greenhouseServer))
        assertEquals(acme.header, acmeServer.takeRequest().headers["Authorization"])
    }
}

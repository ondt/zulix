package dev.ondt.zulix.data

import androidx.lifecycle.SavedStateHandle
import dev.ondt.zulix.data.TwoAccounts.acme
import dev.ondt.zulix.data.TwoAccounts.greenhouse
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class ShownLoginTest {
    @get:Rule val folder = TemporaryFolder()

    private fun shown(logins: ShownLogins, of: SessionState.LoggedIn) = ShownLogin(SavedStateHandle(mapOf(ShownLogin.KEY to of.screensKey)), logins)

    @Test fun `each screen has its own login while two accounts show`() = runTest {
        val world = SessionsWorld(this, folder.root, acme, greenhouse)
        for (account in listOf(acme, greenhouse)) world.show(account)
        testScheduler.advanceTimeBy(1000)
        runCurrent()
        val (first, second) = world.opened
        val logins = ShownLogins()
        logins.add(first)
        logins.add(second)
        assertSame(first, shown(logins, first).get())
        assertSame(second, shown(logins, second).get())
        assertNull(ShownLogin(SavedStateHandle(), logins).orNull)
    }
}

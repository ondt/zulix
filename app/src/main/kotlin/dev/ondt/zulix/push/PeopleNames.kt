package dev.ondt.zulix.push

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.ondt.zulix.core.session.ZulipSession
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.serialization.builtins.serializer
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/** Everyone's full name, as a push about a group has only the ids of the people in it, besides the sender's name. */
@Singleton
class PeopleNames @Inject constructor(@ApplicationContext context: Context) {
    private val names = SavedById(context, "people-names.json", String.serializer())

    val file: File get() = names.file

    /** Reads a file the first time, so call it off the main thread. */
    fun of(userId: Int): String? = names[userId]

    /** Saves the session's names whenever one changes, for as long as it runs. See [SavedById.keep] for [onChange]. */
    suspend fun keep(session: ZulipSession, onChange: () -> Boolean) = names.keep(
        session.state.filterNotNull()
            .map { it.users }
            // Most changes of the state leave the people as they were, so this spares going over all of them.
            .distinctUntilChanged { old, new -> old === new }
            .map { users -> users.mapValues { (_, user) -> user.name } },
        onChange,
    )

    fun clear() = names.clear()
}

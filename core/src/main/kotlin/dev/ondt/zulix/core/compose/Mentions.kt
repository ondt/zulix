package dev.ondt.zulix.core.compose

import dev.ondt.zulix.core.model.User

/** The web app's find_stream_wildcard_mentions (util.ts). Silent ones, `@_**all**`, notify nobody. */
private val Everyone = Regex("""(?:^|[\s"'(/<\[{])@\*\*(all|everyone|stream|channel)\*\*""")

/** The word [text] mentions a whole channel with, such as "all", or null if it doesn't. */
fun mentionOfEveryone(text: String): String? = Everyone.find(text)?.groupValues?.get(1)

/** Whether [text] mentions [user] so that they get a notification, in any of the ways to write it. */
fun mentions(text: String, user: User): Boolean =
    "@**${user.name}**" in text || "@**${user.name}|${user.id}**" in text || "@**|${user.id}**" in text

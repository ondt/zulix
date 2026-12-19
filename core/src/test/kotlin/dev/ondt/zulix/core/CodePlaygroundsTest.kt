package dev.ondt.zulix.core

import dev.ondt.zulix.core.api.Event
import dev.ondt.zulix.core.api.InitialSnapshot
import dev.ondt.zulix.core.api.ZulipJson
import dev.ondt.zulix.core.content.CodePlayground
import dev.ondt.zulix.core.content.CodePlaygrounds
import dev.ondt.zulix.core.content.expandUriTemplate
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.core.session.reduce
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Test

/** Code playgrounds: kept from register and events, picked by language, and their links as the web app makes them. */
class CodePlaygroundsTest {
    private fun expand(template: String, code: String) = expandUriTemplate(template, mapOf("code" to code))

    @Test fun expandsTemplatesAsTheWebAppDoes() {
        // Simple expansion: encodeURIComponent, with ! ' ( ) escaped as well.
        assertEquals(
            "https://play.example/?code=print%28%22hi%21%22%29%0A",
            expand("https://play.example/?code={code}", "print(\"hi!\")\n"),
        )
        assertEquals("https://play.example/a%20b%2Fc*-_.~%27", expand("https://play.example/{code}", "a b/c*-_.~'"))
        assertEquals("https://play.example/%C3%A9%F0%9F%98%80", expand("https://play.example/{code}", "é😀"))
        // Query and fragment forms.
        assertEquals("https://play.example/run?code=x%3D1", expand("https://play.example/run{?code}", "x=1"))
        assertEquals("https://play.example/run?v=2&code=x", expand("https://play.example/run?v=2{&code}", "x"))
        assertEquals("https://play.example/#x=1&y/%25", expand("https://play.example/{#code}", "x=1&y/%"))
        // Reserved expansion keeps reserved characters but still encodes a space and a percent sign.
        assertEquals("https://play.example/a/b?c%20d%25", expand("https://play.example/{+code}", "a/b?c d%"))
        // Path, label and parameter forms, a prefix, and an explode modifier on a string.
        assertEquals("https://play.example/x%2Fy", expand("https://play.example{/code}", "x/y"))
        assertEquals("https://play.example/f.x", expand("https://play.example/f{.code}", "x"))
        assertEquals("https://play.example/run;code=x", expand("https://play.example/run{;code}", "x"))
        assertEquals("https://play.example/run;code", expand("https://play.example/run{;code}", ""))
        assertEquals("https://play.example/run?code=", expand("https://play.example/run{?code}", ""))
        assertEquals("https://play.example/?c=abc", expand("https://play.example/?c={code:3}", "abcdef"))
        assertEquals("https://play.example/?c=abc", expand("https://play.example/?c={code*}", "abc"))
        // Other variables have no value; text that isn't an expression stays.
        assertEquals("https://play.example/?c=x&", expand("https://play.example/?c={code}&{other}", "x"))
        assertEquals("https://play.example/{ code }", expand("https://play.example/{ code }", "x"))
    }

    @Test fun picksPlaygroundsByTheExactLanguage() {
        val rust = CodePlayground(1, "Rust playground", "Rust", "https://play.rust-lang.org/?code={code}")
        val godbolt = CodePlayground(2, "Compiler Explorer", "Rust", "https://godbolt.org/#{code}")
        val python = CodePlayground(3, "Python", "Python", "https://python.example/{code}")
        val playgrounds = CodePlaygrounds(listOf(rust, python, godbolt))
        assertEquals(listOf(rust, godbolt), playgrounds.forLanguage("Rust"))
        assertEquals(emptyList<CodePlayground>(), playgrounds.forLanguage("rust"))
        assertEquals(emptyList<CodePlayground>(), playgrounds.forLanguage(null))
        assertEquals("https://play.rust-lang.org/?code=fn%20main%28%29%20%7B%7D", rust.url("fn main() {}"))
    }

    @Test fun keepsThemFromRegisterAndEvents() {
        var state = RealmState.from(
            Json { ignoreUnknownKeys = true }.decodeFromString(
                InitialSnapshot.serializer(),
                """{"queue_id":"q","last_event_id":0,"user_id":1,
            "realm_playgrounds":[{"id":1,"name":"Python playground","pygments_language":"Python","url_template":"https://python.example.com?code={code}"}]}""",
            ),
        )
        assertEquals(
            listOf(CodePlayground(1, "Python playground", "Python", "https://python.example.com?code={code}")),
            state.codePlaygrounds,
        )
        // The event's shape from the API documentation (zerver/openapi/zulip.yaml at 13.5).
        state = state.reduce(
            Event.parse(
                ZulipJson,
                Json.parseToJsonElement(
                    """{"type": "realm_playgrounds", "realm_playgrounds":
            [{"id": 2, "name": "Rust playground", "pygments_language": "Rust", "url_template": "https://play.rust-lang.org/?code={code}"}],
            "id": 0}""",
                ).jsonObject,
            ),
        )
        assertEquals(listOf("Rust playground"), state.codePlaygrounds.map { it.name })
    }
}

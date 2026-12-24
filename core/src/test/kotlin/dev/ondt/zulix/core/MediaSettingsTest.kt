package dev.ondt.zulix.core

import dev.ondt.zulix.core.api.Event
import dev.ondt.zulix.core.api.ZulipJson
import dev.ondt.zulix.core.model.UserSettings
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.core.session.Unreads
import dev.ondt.zulix.core.session.reduce
import kotlinx.collections.immutable.persistentHashMapOf
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.time.Duration.Companion.seconds

/** The settings that size and animate previews in messages follow the server's events. */
class MediaSettingsTest {
    private val realm = RealmState(
        selfUserId = 1, realmIconUrl = null, featureLevel = 517, emptyTopicName = "general chat", mandatoryTopics = false,
        maxMessageLength = 10000, maxTopicLength = 60, users = persistentHashMapOf(), channels = persistentHashMapOf(),
        folders = persistentHashMapOf(), topicVisibility = persistentHashMapOf(), mutedUserIds = emptySet(),
        unreads = Unreads(), recentDirect = persistentHashMapOf(), settings = UserSettings(), customEmoji = emptyMap(),
        emojiDataUrl = "", isPresenceOff = false, presenceInterval = 60.seconds, presenceOfflineAfter = 140.seconds,
    )

    // Shapes from the server's API documentation (zerver/openapi/zulip.yaml at 13.5).
    private fun event(text: String) = Event.parse(ZulipJson, Json.parseToJsonElement(text).jsonObject)

    @Test fun followsMediaPreviewSize() {
        val changed = realm.reduce(event("""{"type": "realm", "op": "update", "property": "media_preview_size", "value": 150, "id": 1}"""))
        assertEquals(150, changed.mediaPreviewSize)
    }

    @Test fun followsMediaPreviewSizeInADict() {
        val changed = realm.reduce(event("""{"type": "realm", "op": "update_dict", "property": "default", "data": {"media_preview_size": 200}, "id": 1}"""))
        assertEquals(200, changed.mediaPreviewSize)
    }

    @Test fun ignoresOtherRealmSettings() {
        val changed = realm.reduce(event("""{"type": "realm", "op": "update", "property": "description", "value": "Acme", "id": 1}"""))
        assertEquals(realm, changed)
    }

    @Test fun followsAnimatedPreviews() {
        val changed = realm.reduce(event("""{"type": "user_settings", "op": "update", "property": "web_animate_image_previews", "value": "never", "id": 1}"""))
        assertEquals("never", changed.settings.animateImagePreviews)
    }
}

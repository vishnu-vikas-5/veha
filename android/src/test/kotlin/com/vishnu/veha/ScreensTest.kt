package com.vishnu.veha

import android.app.Application
import android.graphics.text.TextRunShaper
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import com.vishnu.veha.data.Prefs
import com.vishnu.veha.ui.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import veha.core.*

private const val PHONE = "w390dp-h844dp-xhdpi"
private const val SMALL = "w360dp-h640dp-xhdpi"

private val NOW = System.currentTimeMillis()
private const val HOUR = 3_600_000L
private fun id(n: Int) = Id16(ByteArray(16) { n.toByte() })
private val key = PublicIdentity(ByteArray(32), ByteArray(32))
private fun person(id: String, name: String, state: ContactState = ContactState.VERIFIED) = Contact(id, name, key, state, NOW)
private fun message(n: Int, text: String, mine: Boolean, status: DeliveryStatus, hops: Int, ago: Long) =
    StoredMessage(id(n), "m", if (mine) Direction.OUT else Direction.IN, text, NOW - ago, NOW + HOUR, status, hops)

private val chats = listOf(
    Conversation("m", "Meera", "Reached the bus stand, see you soon", NOW - 60_000, DeliveryStatus.RELAYED, Direction.OUT, 1),
    Conversation("a", "அம்மா", "சாப்பிட்டியா?", NOW - 90 * 60_000, DeliveryStatus.DELIVERED, Direction.IN, 3),
    Conversation("r", "Rahul", "Hostel gate is closed, use the side door", NOW - 26 * HOUR, DeliveryStatus.QUEUED, Direction.OUT, 0),
    Conversation("k", "Karthik", "Got it, thanks", NOW - 75 * HOUR, DeliveryStatus.DELIVERED, Direction.OUT, 1),
)
private val talk = listOf(
    message(1, "Are you leaving now? The network is down again.", false, DeliveryStatus.DELIVERED, 2, 12 * 60_000),
    message(2, "Yes, leaving. This message will find its way to you.", true, DeliveryStatus.DELIVERED, 3, 9 * 60_000),
    message(3, "சரி, கிழக்கு வாசலுக்கு வா.", false, DeliveryStatus.DELIVERED, 2, 6 * 60_000),
    message(4, "Reached the bus stand, see you soon", true, DeliveryStatus.RELAYED, 1, 60_000),
)
private val five = MeshState(true, true, listOf("a1", "b2", "c3", "d4", "e5"), setOf("a1", "b2", "c3"), 12)

@Composable
private fun Framed(tab: Tab? = null, still: Boolean = true, content: @Composable () -> Unit) = VehaTheme(still) {
    Column(Modifier.fillMaxSize().background(Veha.Cream)) {
        Box(Modifier.weight(1f)) { content() }
        tab?.let { BottomBar(it, {}) }
    }
}

@Composable private fun Unlock() = Framed { PinScreen(3, null, {}, {}, onFingerprint = {}) }
@Composable private fun Chats(list: List<Conversation> = chats) = Framed(Tab.CHATS) { ChatsScreen(list, 5, {}, {}, {}) }
@Composable private fun Talk(messages: List<StoredMessage> = talk, state: ContactState = ContactState.VERIFIED) =
    Framed { ConversationScreen(person("m", "Meera", state), messages, {}, {}, {}) }
@Composable private fun Mesh(state: MeshState = five, m: StoredMessage? = talk.last(), to: String? = "a1") =
    Framed(Tab.MESH) { MeshScreen(state, m?.let { Followed("Meera", it, to) }, PowerMode.SAVER) {} }

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = PHONE, application = Application::class)
class ScreenshotTest {
    private fun shot(name: String, content: @Composable () -> Unit) = captureRoboImage("screenshots/$name.png", content = content)

    @Test fun unlock() = shot("01-unlock") { Unlock() }
    @Test fun chats() = shot("02-chats") { Chats() }
    @Test fun conversation() = shot("03-conversation") { Talk() }
    @Test fun mesh() = shot("04-mesh") { Mesh() }
    @Test fun welcome() = shot("05-welcome") { Framed { WelcomeScreen({}, {}) } }
    @Test fun name() = shot("06-name") { Framed { NameScreen(false, false, null, {}, {}) { _, _ -> } } }
    @Test fun explain() = shot("07-permissions") { Framed { ExplainScreen(false, {}, {}) } }
    @Test fun contacts() = shot("08-contacts") {
        Framed(Tab.CONTACTS) { ContactsScreen(listOf(person("m", "Meera"), person("a", "அம்மா", ContactState.UNVERIFIED), person("r", "Rahul", ContactState.KEY_CHANGED)), {}, {}, {}, {}) }
    }
    @Test fun myCode() = shot("09-my-code") { Framed { MyCodeScreen("Vishnu", "veha1:" + "Ab3_x9-Q".repeat(23), {}, {}) } }
    @Test fun verify() = shot("10-verify") {
        Framed { VerifyScreen(Verification(person("m", "Meera", ContactState.UNVERIFIED), (0 until 12).joinToString(" ") { "%05d".format(it * 7919 % 100000) }), {}, {}, {}) }
    }
    @Test fun keyWarning() = shot("11-key-changed") { Framed { KeyWarningScreen("Meera", {}, {}, {}) } }
    @Test fun settings() = shot("12-settings") { Framed(Tab.SETTINGS) { SettingsScreen(Prefs(name = "Vishnu"), true, {}, {}, {}, {}, {}, {}) } }
    @Test fun log() = shot("13-security-log") {
        Framed { LogScreen(listOf(SecurityEvent(NOW, SecurityEventType.UNLOCK_FAILED, null), SecurityEvent(NOW - HOUR, SecurityEventType.CONTACT_VERIFIED, "m"),
            SecurityEvent(NOW - 30 * HOUR, SecurityEventType.KEY_CHANGED, "m"), SecurityEvent(NOW - 50 * HOUR, SecurityEventType.DATA_EXPORTED, null)), mapOf("m" to "Meera")) {} }
    }
    @Test fun backup() = shot("14-backup") { Framed { BackupScreen(false, null, {}) {} } }
    @Test fun choosePin() = shot("15-choose-pin") { Framed { PinScreen(2, "Those did not match. Start again", {}, {}, title = "Choose a 6-digit PIN") } }
    @Test fun noChats() = shot("16-no-chats") { Chats(emptyList()) }
    @Test fun delivered() = shot("17-delivered") { Talk(talk.dropLast(1) + message(4, "Reached the bus stand, see you soon", true, DeliveryStatus.DELIVERED, 3, 60_000)) }
    @Test fun meshDelivered() = shot("18-mesh-delivered") { Mesh(m = message(4, "x", true, DeliveryStatus.DELIVERED, 3, 1)) }
    @Test fun meshOff() = shot("19-mesh-off") { Mesh(MeshState(), null) }
    @Test @Config(qualifiers = SMALL) fun smallUnlock() = shot("20-small-unlock") { Unlock() }
    @Test @Config(qualifiers = SMALL) fun smallMesh() = shot("21-small-mesh") { Mesh() }
    @Test @Config(qualifiers = SMALL, fontScale = 1.5f) fun largeText() = shot("22-large-text-chats") { Chats() }
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = PHONE, application = Application::class)
class InterfaceTest {
    @get:Rule val ui = createComposeRule()

    private fun touchTargets(content: @Composable () -> Unit) {
        ui.setContent(content)
        val clickable = ui.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.OnClick))
        val count = clickable.fetchSemanticsNodes().size
        assertTrue("found controls", count > 0)
        repeat(count) { clickable[it].assertHeightIsAtLeast(47.9.dp).assertWidthIsAtLeast(47.9.dp) }
    }
    @Test fun `unlock controls are at least 48 dp`() = touchTargets { Unlock() }
    @Test fun `chats controls are at least 48 dp`() = touchTargets { Chats() }
    @Test fun `conversation controls are at least 48 dp`() = touchTargets { Talk() }
    @Test fun `mesh controls are at least 48 dp`() = touchTargets { Mesh(MeshState()) }

    @Test fun `typing and sending hands over trimmed text once and clears the box`() {
        val sent = mutableListOf<String>()
        ui.setContent { Framed { ConversationScreen(person("m", "Meera"), talk, {}, {}, { sent += it }) } }
        ui.onNodeWithContentDescription("Send").performClick()
        ui.onNodeWithContentDescription("Message").performTextInput("  வருகிறேன்  ")
        ui.onNodeWithContentDescription("Send").performClick()
        ui.onNodeWithContentDescription("Send").performClick()
        assertEquals(listOf("வருகிறேன்"), sent)
    }

    @Test fun `every status has words`() {
        ui.setContent { Chats() }
        listOf("Relayed · 1 hop", "Received · 3 hops", "Queued · waiting for a phone", "Delivered · 1 hop").forEach { ui.onNodeWithText(it, useUnmergedTree = true).assertExists() }
    }

    @Test fun `text colours pass WCAG AA`() {
        fun ratio(a: Color, b: Color): Float { val (x, y) = listOf(a.luminance(), b.luminance()).sortedDescending(); return (x + .05f) / (y + .05f) }
        with(Veha) {
            for ((ink, ground) in listOf(Dark to Cream, Dark to Card, Dark to Teal, Cocoa to Cream, Cocoa to Card, Cocoa to Line, Cream to Cocoa, Cream to Dark, Teal to Dark))
                assertTrue("$ink on $ground is ${ratio(ink, ground)}", ratio(ink, ground) >= 4.5f)
        }
    }

    @Test fun `Tamil uses the bundled font in every weight`() {
        val res = androidx.test.core.app.ApplicationProvider.getApplicationContext<Application>().resources
        val text = "வணக்கம் சாப்பிட்டியா"
        for (weight in listOf(400, 500, 600, 700)) {
            val paint = android.graphics.Paint().apply { typeface = Fonts.typeface(res, weight); textSize = 40f }
            val glyphs = TextRunShaper.shapeTextRun(text, 0, text.length, 0, text.length, 0f, 0f, false, paint)
            var tamil = 0
            for (i in 0 until glyphs.glyphCount()) {
                assertNotEquals("missing glyph", 0, glyphs.getGlyphId(i))
                // Only the bundled Tamil font is set up with a width axis.
                if (glyphs.getFont(i).axes.orEmpty().any { it.tag == "wdth" }) tamil++
            }
            assertTrue("$tamil of ${glyphs.glyphCount()} glyphs are from the bundled font", tamil >= glyphs.glyphCount() - 1)
        }
    }

    @Test fun `avatar letter keeps Tamil vowel signs with their consonant`() {
        assertEquals("மீ", initial("மீரா")); assertEquals("M", initial(" meera")); assertEquals("?", initial(" "))
    }
}

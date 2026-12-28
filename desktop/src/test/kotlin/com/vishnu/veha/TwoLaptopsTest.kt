package com.vishnu.veha

import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import com.vishnu.veha.ui.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import veha.core.*
import java.io.File
import java.nio.file.Path
import kotlin.random.Random

/** Whole laptop apps, without the window frame, talking over this computer's real network. */
class TwoLaptopsTest {
    private val port = Random.nextInt(40_000, 48_000)
    private fun engine(dir: Path, name: String) = DesktopEngine(dir.resolve(name).toFile(), port, memBytes = 8 * 1024 * 1024)
    private suspend fun until(what: String, seconds: Int = 20, check: suspend () -> Boolean) {
        repeat(seconds * 20) { if (check()) return; delay(50) }
        fail<Unit>(what)
    }
    private object NoDesk : Desk {
        override suspend fun openFile(title: String): ByteArray? = null
        override suspend fun saveFile(title: String, name: String, bytes: ByteArray) = false
        override fun copy(text: String) = Unit
    }
    private suspend fun befriend(a: DesktopEngine, b: DesktopEngine): Pair<String, String> {
        val inA = (a.scan(b.myCard()) as ScanResult.Added).contact.id
        val inB = (b.scan(a.myCard()) as ScanResult.Added).contact.id
        assertEquals(a.verification(inA).safetyNumber, b.verification(inB).safetyNumber)
        a.markVerified(inA); b.markVerified(inB)
        return inA to inB
    }

    @Test fun `messages, a locked screen, a restart and a third laptop in between`(@TempDir dir: Path) = runBlocking {
        val a = engine(dir, "a"); var c = engine(dir, "c")
        a.createIdentity("Vishnu", "correct horse battery"); c.createIdentity("Meera", "another long phrase")
        val (cInA, aInC) = befriend(a, c)
        a.send(cInA, "Can you hear me without internet?")
        until("delivered") { a.messages(cInA).single().status == DeliveryStatus.DELIVERED }
        assertEquals(1, a.messages(cInA).single().hops)
        assertEquals("Can you hear me without internet?", c.messages(aInC).single().text)

        c.lock()
        a.send(cInA, "Read this later")
        until("handed over") { a.messages(cInA).last().status == DeliveryStatus.RELAYED }
        delay(300); assertEquals(DeliveryStatus.RELAYED, a.messages(cInA).last().status, "no receipt while locked")
        assertTrue(c.unlock("wrong passphrase") is UnlockResult.Wrong)
        assertTrue(c.unlock("another long phrase") is UnlockResult.Opened)
        until("read after unlocking") { a.messages(cInA).last().status == DeliveryStatus.DELIVERED }

        // C leaves. A hands the message to B and leaves too. B alone carries it to C.
        c.close()
        val b = engine(dir, "b"); b.createIdentity("Stranger", "a third long phrase")
        a.send(cInA, "Carried by someone else")
        until("stranger carries it") { a.messages(cInA).last().status == DeliveryStatus.RELAYED && b.mesh.value.carried >= 1 }
        assertTrue(b.conversations().isEmpty())
        a.close()
        c = engine(dir, "c")
        assertEquals(Stage.LOCKED, c.stage.value)
        assertTrue(c.unlock("another long phrase") is UnlockResult.Opened)
        until("arrived through the stranger") { c.messages(aInC).lastOrNull()?.text == "Carried by someone else" }
        assertEquals(2, c.messages(aInC).last().hops)
        assertEquals(3, c.messages(aInC).size)
        b.close(); c.close()

        for (f in dir.toFile().walk().filter { it.isFile && it.name != "settings.properties" }) {
            val raw = f.readBytes().toString(Charsets.UTF_8)
            for (word in listOf("internet", "Carried by", "Meera", "SQLite format 3")) assertFalse(raw.contains(word), "${f.name} shows $word")
        }
    }

    @Test fun `a folder can be open only once`(@TempDir dir: Path) {
        engine(dir, "x").use { assertThrows(Exception::class.java) { engine(dir, "x") } }
    }

    @Test fun `a code can be read from a picture of the screen`() = runBlocking {
        val card = "veha1:" + "Ab3_x9-Q".repeat(23)
        val scene = ImageComposeScene(500, 900, Density(1f)) { DesktopTheme(true) { MyCodeScreen("Vishnu", card, {}, "Add someone", onCopy = {}, onScan = {}) } }
        assertEquals(card, readQr(scene.render().encodeToData(EncodedImageFormat.PNG)!!.bytes)); scene.close()
        assertNull(readQr(ByteArray(20))); assertNull(readQr(File("icons/veha.png").readBytes()))
    }

    @Test fun `draw the windows`(@TempDir dir: Path) = runBlocking {
        File("screenshots").mkdirs()
        val a = engine(dir, "a"); val b = engine(dir, "b")
        suspend fun shot(e: DesktopEngine, name: String, w: Int = 1160, h: Int = 780, click: List<Pair<Int, Int>> = emptyList()) {
            val scene = ImageComposeScene(w * 2, h * 2, Density(2f)) { DesktopTheme(true) { DesktopApp(e, NoDesk) } }
            var t = 0L
            suspend fun settle() = repeat(14) { scene.render(t); t += 50_000_000; delay(30) }
            settle()
            for ((x, y) in click) {
                val at = androidx.compose.ui.geometry.Offset(x * 2f, y * 2f)
                scene.sendPointerEvent(androidx.compose.ui.input.pointer.PointerEventType.Move, at)
                scene.sendPointerEvent(androidx.compose.ui.input.pointer.PointerEventType.Press, at, buttons = androidx.compose.ui.input.pointer.PointerButtons(isPrimaryPressed = true), button = androidx.compose.ui.input.pointer.PointerButton.Primary)
                scene.sendPointerEvent(androidx.compose.ui.input.pointer.PointerEventType.Release, at, button = androidx.compose.ui.input.pointer.PointerButton.Primary)
                settle()
            }
            File("screenshots/$name.png").writeBytes(scene.render(t).encodeToData(EncodedImageFormat.PNG)!!.bytes)
            scene.close()
        }
        shot(a, "01-welcome"); shot(a, "02-create", click = listOf(860 to 430))
        a.createIdentity("Vishnu", "correct horse battery"); b.createIdentity("Meera", "another long phrase")
        val (bInA, aInB) = befriend(a, b)
        a.send(bInA, "Wi-Fi is up but the internet is down. Does this reach you?")
        until("delivered") { a.messages(bInA).single().status == DeliveryStatus.DELIVERED }
        b.send(aInB, "ஆமா, வந்துடுச்சு! Working fine here."); until("answer") { a.messages(bInA).size == 2 }
        a.send(bInA, "Good. See you at the library at five"); until("second") { a.messages(bInA).last().status == DeliveryStatus.DELIVERED }
        shot(a, "03-chats"); shot(a, "04-conversation", click = listOf(290 to 225)); shot(a, "05-mesh", click = listOf(50 to 130))
        shot(a, "06-contacts", click = listOf(50 to 200)); shot(a, "07-settings", click = listOf(50 to 270)); shot(a, "10-my-code", click = listOf(50 to 200, 200 to 125)); shot(a, "11-add", click = listOf(50 to 200, 370 to 125)); shot(a, "08-narrow", 480, 760, listOf(240 to 225))
        a.lock(); shot(a, "09-locked")
        a.close(); b.close()
    }
}

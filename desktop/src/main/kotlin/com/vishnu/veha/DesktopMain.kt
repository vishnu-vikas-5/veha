package com.vishnu.veha

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.awt.Dimension
import java.awt.FileDialog
import java.awt.Frame
import java.awt.Taskbar
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import java.awt.event.WindowEvent
import java.awt.event.WindowFocusListener
import java.io.File
import java.io.IOException
import javax.swing.JOptionPane

private class SystemDesk(private val frame: Frame) : Desk {
    @Volatile var dialogOpen = false
    private fun ask(title: String, mode: Int, name: String?): File? {
        dialogOpen = true
        try {
            val d = FileDialog(frame, title, mode).apply { file = name; isVisible = true }
            return d.file?.let { File(d.directory, it) }
        } finally { dialogOpen = false }
    }
    override suspend fun openFile(title: String): ByteArray? {
        val file = ask(title, FileDialog.LOAD, null) ?: return null
        return withContext(Dispatchers.IO) { try { file.takeIf { it.length() < 200_000_000 }?.readBytes() } catch (_: IOException) { null } }
    }
    override suspend fun saveFile(title: String, name: String, bytes: ByteArray): Boolean {
        val file = ask(title, FileDialog.SAVE, name) ?: return false
        return withContext(Dispatchers.IO) { try { file.writeBytes(bytes); true } catch (_: IOException) { false } }
    }
    override fun copy(text: String) = Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(text), null)
}

fun main() {
    val engine = try { DesktopEngine(DesktopEngine.defaultFolder()) } catch (_: AlreadyRunning) {
        JOptionPane.showMessageDialog(null, "Veha is already open."); return
    }
    val icon = checkNotNull(DesktopEngine::class.java.getResource("/veha-icon.png")).openStream().use { org.jetbrains.skia.Image.makeFromEncoded(it.readBytes()).toComposeImageBitmap() }
    application {
        Window(onCloseRequest = { engine.close(); exitApplication() }, title = "Veha", state = rememberWindowState(width = 1160.dp, height = 780.dp), icon = BitmapPainter(icon)) {
            val desk = remember { window.minimumSize = Dimension(420, 560); SystemDesk(window) }
            var leftAt by remember { mutableStateOf<Long?>(null) }
            LaunchedEffect(Unit) {
                window.addWindowFocusListener(object : WindowFocusListener {
                    override fun windowGainedFocus(e: WindowEvent) { leftAt = null }
                    override fun windowLostFocus(e: WindowEvent) { if (!desk.dialogOpen) leftAt = System.nanoTime() }
                })
                engine.onArrival = {
                    if (!window.isFocused && Taskbar.isTaskbarSupported()) Taskbar.getTaskbar().run { if (isSupported(Taskbar.Feature.USER_ATTENTION)) requestUserAttention(true, false) }
                }
            }
            LaunchedEffect(leftAt) {
                val left = leftAt ?: return@LaunchedEffect
                while (System.nanoTime() - left < engine.prefs.value.autoLockSeconds * 1_000_000_000L) delay(1_000)
                engine.lock()
            }
            DesktopTheme { DesktopApp(engine, desk) }
        }
    }
}

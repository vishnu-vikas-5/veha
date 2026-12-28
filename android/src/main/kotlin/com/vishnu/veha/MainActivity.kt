package com.vishnu.veha

import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
import com.vishnu.veha.ui.Fingerprint
import com.vishnu.veha.ui.Root
import kotlinx.coroutines.launch
import javax.crypto.Cipher

class MainActivity : FragmentActivity(), Fingerprint {
    private val engine get() = (application as VehaApp).engine

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT), SystemBarStyle.dark(Color.TRANSPARENT))
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 29) window.isNavigationBarContrastEnforced = false
        // Keep chats out of the recent-apps preview.
        if (Build.VERSION.SDK_INT >= 33) setRecentsScreenshotEnabled(false) else window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        setContent { Root(engine, this) }
    }

    override val available get() = BiometricManager.from(this).canAuthenticate(BIOMETRIC_STRONG) == BiometricManager.BIOMETRIC_SUCCESS

    override fun unlock(done: (Boolean) -> Unit) {
        lifecycleScope.launch {
            val cipher = engine.fingerprintUnlockCipher() ?: return@launch done(false)
            prompt("Unlock Veha", "Use PIN", cipher) { ok -> if (ok != null) engine.unlock(ok); done(ok != null) }
        }
    }

    override fun enable(done: (Boolean) -> Unit) {
        lifecycleScope.launch {
            prompt("Turn on fingerprint unlock", "Cancel", engine.fingerprintEnrolCipher()) { ok -> if (ok != null) engine.enableFingerprint(ok); done(ok != null) }
        }
    }

    private fun prompt(title: String, cancel: String, cipher: Cipher, result: suspend (Cipher?) -> Unit) {
        val callback = object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(r: BiometricPrompt.AuthenticationResult) { lifecycleScope.launch { result(r.cryptoObject?.cipher) } }
            override fun onAuthenticationError(code: Int, message: CharSequence) { lifecycleScope.launch { result(null) } }
        }
        val info = BiometricPrompt.PromptInfo.Builder().setTitle(title).setNegativeButtonText(cancel).setAllowedAuthenticators(BIOMETRIC_STRONG).build()
        BiometricPrompt(this, ContextCompat.getMainExecutor(this), callback).authenticate(info, BiometricPrompt.CryptoObject(cipher))
    }
}

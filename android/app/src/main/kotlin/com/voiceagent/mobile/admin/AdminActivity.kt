package com.voiceagent.mobile.admin

import android.os.Bundle
import android.widget.Toast
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import com.voiceagent.mobile.VoiceAgentApplication
import com.voiceagent.mobile.admin.security.AdminGuard
import com.voiceagent.mobile.diagnostics.DiagnosticsLog
import kotlinx.coroutines.delay

/** Offline admin console. Launched from the setup screen and gated by an optional local PIN. */
class AdminActivity : FragmentActivity() {
    private val viewModel: AdminViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = application as VoiceAgentApplication
        setContent {
            // Follow the system night mode; the XML theme resolves the same palette via values-night.
            val colorScheme = if (isSystemInDarkTheme()) {
                darkColorScheme(
                    primary = Color(0xFFE7E9EC), // ink
                    onPrimary = Color(0xFF141619), // on_ink
                    secondary = Color(0xFF969CA3), // muted
                    onSecondary = Color(0xFF141619), // on_ink
                    background = Color(0xFF141619), // paper
                    onBackground = Color(0xFFE7E9EC), // ink
                    surface = Color(0xFF1C1F23), // surface
                    onSurface = Color(0xFFE7E9EC), // ink
                    surfaceVariant = Color(0xFF24282D), // soft
                    onSurfaceVariant = Color(0xFF969CA3), // muted
                    error = Color(0xFFF08A80), // bad
                    onError = Color(0xFF141619), // on_ink
                    outline = Color(0xFF2D3136), // line
                )
            } else {
                lightColorScheme(
                    primary = Color(0xFF1B1D20), // ink
                    onPrimary = Color(0xFFFFFFFF), // on_ink
                    secondary = Color(0xFF6A6F75), // muted
                    onSecondary = Color(0xFFFFFFFF), // on_ink
                    background = Color(0xFFF4F5F6), // paper
                    onBackground = Color(0xFF1B1D20), // ink
                    surface = Color(0xFFFFFFFF), // surface
                    onSurface = Color(0xFF1B1D20), // ink
                    surfaceVariant = Color(0xFFECEEF0), // soft
                    onSurfaceVariant = Color(0xFF6A6F75), // muted
                    error = Color(0xFFB3261E), // bad
                    onError = Color(0xFFFFFFFF), // on_ink
                    outline = Color(0xFFDCDFE3), // line
                )
            }
            MaterialTheme(colorScheme = colorScheme) {
                var unlocked by remember {
                    mutableStateOf(!AdminGuard.isConfigured(app.preferences))
                }
                if (unlocked) {
                    AdminApp(viewModel, app, onClose = { finish() })
                } else {
                    UnlockScreen(
                        app = app,
                        onUnlocked = { unlocked = true },
                        onBiometric = { showBiometricPrompt { unlocked = true } },
                    )
                }
            }
        }
    }

    private fun showBiometricPrompt(onSuccess: () -> Unit) {
        if (BiometricManager.from(this).canAuthenticate(
                BiometricManager.Authenticators.BIOMETRIC_STRONG,
            ) != BiometricManager.BIOMETRIC_SUCCESS
        ) {
            Toast.makeText(this, "No strong biometric sensor is available", Toast.LENGTH_LONG).show()
            return
        }
        val callback = object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                DiagnosticsLog.record("INFO", "admin", "unlocked with biometrics")
                onSuccess()
            }

            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                Toast.makeText(this@AdminActivity, errString, Toast.LENGTH_LONG).show()
            }

            override fun onAuthenticationFailed() {
                Toast.makeText(this@AdminActivity, "Biometric not recognised", Toast.LENGTH_SHORT).show()
            }
        }
        BiometricPrompt(this, ContextCompat.getMainExecutor(this), callback).authenticate(
            BiometricPrompt.PromptInfo.Builder()
                .setTitle("Unlock admin panel")
                .setSubtitle("Confirm with your biometric")
                .setNegativeButtonText("Use PIN")
                .build(),
        )
    }
}

@Composable
private fun UnlockScreen(
    app: VoiceAgentApplication,
    onUnlocked: () -> Unit,
    onBiometric: () -> Unit,
) {
    var pin by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var lockRemainingMs by remember { mutableStateOf(AdminGuard.lockRemainingMs(app.preferences)) }
    LaunchedEffect(lockRemainingMs) {
        if (lockRemainingMs > 0L) {
            delay(1_000)
            lockRemainingMs = AdminGuard.lockRemainingMs(app.preferences)
        }
    }
    val biometricAvailable = remember {
        BiometricManager.from(app).canAuthenticate(
            BiometricManager.Authenticators.BIOMETRIC_STRONG,
        ) == BiometricManager.BIOMETRIC_SUCCESS
    }

    Column(modifier = Modifier.fillMaxSize().padding(24.dp)) {
        Text("Admin panel locked", style = MaterialTheme.typography.headlineSmall)
        Text("Enter the local PIN configured for this device.", style = MaterialTheme.typography.bodyMedium)
        OutlinedTextField(
            value = pin,
            onValueChange = { pin = it.filter(Char::isDigit).take(8) },
            label = { Text("Admin PIN") },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.NumberPassword,
                imeAction = ImeAction.Done,
            ),
        )
        Button(
            enabled = lockRemainingMs == 0L,
            onClick = {
                if (AdminGuard.verify(app.preferences, pin)) {
                    DiagnosticsLog.record("INFO", "admin", "unlocked with PIN")
                    onUnlocked()
                } else {
                    val remaining = AdminGuard.lockRemainingMs(app.preferences)
                    lockRemainingMs = remaining
                    error = if (remaining > 0L) {
                        "Too many attempts. Try again in ${(remaining + 999) / 1_000} s"
                    } else {
                        "Incorrect PIN"
                    }
                }
            },
        ) { Text("Unlock") }
        if (biometricAvailable && app.preferences.adminBiometricEnabled) {
            OutlinedButton(onClick = onBiometric) { Text("Use biometrics") }
        }
        if (lockRemainingMs > 0L) {
            Text("PIN entry locked for ${(lockRemainingMs + 999) / 1_000} s")
        } else {
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        }
    }
}

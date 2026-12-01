package com.voiceagent.mobile.admin

import androidx.biometric.BiometricManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.voiceagent.mobile.VoiceAgentApplication
import com.voiceagent.mobile.admin.security.AdminGuard
import com.voiceagent.mobile.installAction
import com.voiceagent.mobile.languageDisplayName
import com.voiceagent.mobile.persistence.BookingStatus
import com.voiceagent.mobile.persistence.PersistenceSnapshot
import com.voiceagent.mobile.persistence.core.RoomInventoryAllocator
import com.voiceagent.mobile.speech.SpeechModelManager
import kotlinx.coroutines.delay

private enum class AdminTab(val label: String, val glyph: String) {
    DASHBOARD("Dashboard", "D"),
    PROFILE("Hotel", "H"),
    INVENTORY("Rooms", "R"),
    BOOKINGS("Bookings", "B"),
    LANGUAGE("Language", "L"),
    CONVERSATION("Dialogue", "C"),
    STT("STT", "S"),
    TTS("TTS", "T"),
    MODELS("Models", "M"),
    DIAGNOSTICS("Diagnostics", "?"),
    SECURITY("Security", "P"),
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AdminApp(
    viewModel: AdminViewModel,
    app: VoiceAgentApplication,
    onClose: () -> Unit,
) {
    val snapshot by viewModel.snapshot.collectAsStateWithLifecycle()
    val message by viewModel.message.collectAsStateWithLifecycle()
    var tabName by rememberSaveable { mutableStateOf(AdminTab.DASHBOARD.name) }
    val tab = AdminTab.entries.firstOrNull { it.name == tabName } ?: AdminTab.DASHBOARD

    LaunchedEffect(message) {
        if (message != null) {
            delay(3_500)
            viewModel.consumeMessage()
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Hotel voice agent - admin") },
                actions = { TextButton(onClick = onClose) { Text("Close") } },
            )
        },
    ) { padding ->
        Row(modifier = Modifier.padding(padding).fillMaxSize()) {
            NavigationRail(modifier = Modifier.verticalScroll(rememberScrollState())) {
                AdminTab.entries.forEach { item ->
                    NavigationRailItem(
                        selected = tab == item,
                        onClick = { tabName = item.name },
                        icon = { Text(item.glyph) },
                        label = { Text(item.label) },
                    )
                }
            }
            Surface(modifier = Modifier.fillMaxSize()) {
                Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
                    if (message != null) {
                        Card(modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp)) {
                            Text(message.orEmpty(), modifier = Modifier.padding(12.dp))
                        }
                    }
                    when (tab) {
                        AdminTab.DASHBOARD -> DashboardScreen(viewModel, app, snapshot)
                        AdminTab.PROFILE -> HotelProfileScreen(viewModel, app)
                        AdminTab.INVENTORY -> InventoryScreen(viewModel, snapshot)
                        AdminTab.BOOKINGS -> BookingsScreen(viewModel, snapshot)
                        AdminTab.LANGUAGE -> LanguageScreen(viewModel, app)
                        AdminTab.CONVERSATION -> ConversationScreen(viewModel, app)
                        AdminTab.STT -> SttScreen(viewModel, app)
                        AdminTab.TTS -> TtsScreen(viewModel, app)
                        AdminTab.MODELS -> ModelsScreen(viewModel, app)
                        AdminTab.DIAGNOSTICS -> DiagnosticsScreen(viewModel, app)
                        AdminTab.SECURITY -> SecurityScreen(viewModel, app)
                    }
                }
            }
        }
    }
}

@Composable
private fun DashboardScreen(
    viewModel: AdminViewModel,
    app: VoiceAgentApplication,
    snapshot: PersistenceSnapshot,
) {
    val confirmed = snapshot.bookings.count { it.status == BookingStatus.CONFIRMED }
    val cancelled = snapshot.bookings.count { it.status == BookingStatus.CANCELLED }
    val capacity = snapshot.inventory.sumOf { it.capacity }
    val reserved = snapshot.inventory.sumOf { it.reserved }
    // Restore input holds a pasted backup with guest PII; keep it in memory only, like the
    // passphrases below. Non-secret drafts and selections are restoreable across rotation.
    var restoreText by remember { mutableStateOf("") }
    // Passphrases are secrets: keep them in memory only, never in the saved-state bundle.
    var backupPassphrase by remember { mutableStateOf("") }
    var restorePassphrase by remember { mutableStateOf("") }

    Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Metric("Bookings", snapshot.bookings.size.toString(), Modifier.weight(1f))
            Metric("Confirmed", confirmed.toString(), Modifier.weight(1f))
            Metric("Cancelled", cancelled.toString(), Modifier.weight(1f))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Metric("Calls", snapshot.calls.size.toString(), Modifier.weight(1f))
            Metric("Capacity", capacity.toString(), Modifier.weight(1f))
            Metric("Reserved", reserved.toString(), Modifier.weight(1f))
        }
        Spacer8()
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { viewModel.refresh() }) { Text("Refresh") }
            OutlinedButton(onClick = { viewModel.exportCsv() }) { Text("Export CSV") }
        }
        OutlinedTextField(
            value = backupPassphrase,
            onValueChange = { backupPassphrase = it },
            label = { Text("Backup passphrase (8+ characters, not blank)") },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { viewModel.createEncryptedBackup(backupPassphrase) }) {
                Text("Encrypted backup")
            }
            OutlinedButton(onClick = { viewModel.createLegacyBackup() }) { Text("Legacy backup") }
        }
        Spacer8()
        OutlinedTextField(
            value = restoreText,
            onValueChange = { restoreText = it },
            label = { Text("Paste VBACKUP1 / VBACKUP2 backup to restore") },
            modifier = Modifier.fillMaxWidth(),
            minLines = 3,
        )
        OutlinedTextField(
            value = restorePassphrase,
            onValueChange = { restorePassphrase = it },
            label = { Text("Passphrase (only for VBACKUP2)") },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
        )
        Button(onClick = {
            viewModel.restoreBackup(restoreText, restorePassphrase) { success ->
                val (text, passphrase) =
                    restoreFieldsAfterAttempt(restoreText, restorePassphrase, success)
                restoreText = text
                restorePassphrase = passphrase
            }
        }) { Text("Restore backup") }
        Spacer8()
        viewModel.statusLines().forEach { Text(it, style = MaterialTheme.typography.bodyMedium) }
        Text(
            "VBACKUP2 is AES-GCM encrypted with a passphrase that is never stored. VBACKUP1 is " +
                "plaintext and included only for older archives. Backups stay on this device.",
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

@Composable
private fun Metric(title: String, value: String, modifier: Modifier) {
    Card(modifier = modifier.padding(top = 8.dp)) {
        Column(modifier = Modifier.padding(12.dp)) {
            Text(title, style = MaterialTheme.typography.labelMedium)
            Text(value, style = MaterialTheme.typography.headlineSmall)
        }
    }
}

@Composable
private fun HotelProfileScreen(viewModel: AdminViewModel, app: VoiceAgentApplication) {
    var name by rememberSaveable { mutableStateOf(app.preferences.hotelName) }
    var address by rememberSaveable { mutableStateOf(app.preferences.hotelAddress) }
    var phone by rememberSaveable { mutableStateOf(app.preferences.hotelPhone) }
    var email by rememberSaveable { mutableStateOf(app.preferences.hotelEmail) }

    Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        OutlinedTextField(name, { name = it }, label = { Text("Hotel name") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
        OutlinedTextField(address, { address = it }, label = { Text("Address") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
        OutlinedTextField(phone, { phone = it }, label = { Text("Front desk phone") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
        OutlinedTextField(email, { email = it }, label = { Text("Email") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
        Spacer8()
        Button(onClick = { viewModel.saveHotelProfile(name, address, phone, email) }) { Text("Save profile") }
    }
}

@Composable
private fun InventoryScreen(viewModel: AdminViewModel, snapshot: PersistenceSnapshot) {
    var newType by rememberSaveable { mutableStateOf("") }
    var newCapacity by rememberSaveable { mutableStateOf("5") }

    Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        snapshot.inventory.forEach { item ->
            Card(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                Column(modifier = Modifier.fillMaxWidth().padding(12.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            item.roomType,
                            style = MaterialTheme.typography.titleSmall,
                            modifier = Modifier.weight(1f, fill = false),
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text("${item.reserved}/${item.capacity}")
                    }
                    Spacer8()
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OutlinedButton(
                            modifier = Modifier.semantics {
                                contentDescription = decreaseCapacityLabel(item.roomType)
                            },
                            onClick = { viewModel.updateCapacity(item.roomType, item.capacity - 1) },
                            enabled = item.capacity > item.reserved,
                        ) { Text("-") }
                        OutlinedButton(
                            modifier = Modifier.semantics {
                                contentDescription = increaseCapacityLabel(item.roomType)
                            },
                            onClick = { viewModel.updateCapacity(item.roomType, item.capacity + 1) },
                        ) { Text("+") }
                        OutlinedButton(
                            modifier = Modifier.semantics {
                                contentDescription = removeRoomTypeLabel(item.roomType)
                            },
                            onClick = { viewModel.removeRoomType(item.roomType) },
                            enabled = item.reserved == 0 && RoomInventoryAllocator.canRemove(item.roomType),
                        ) { Text("Remove") }
                    }
                }
            }
        }
        Spacer8()
        OutlinedTextField(newType, { newType = it }, label = { Text("New room type") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
        OutlinedTextField(newCapacity, { newCapacity = it.filter(Char::isDigit) }, label = { Text("Capacity") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
        Spacer8()
        Button(onClick = {
            viewModel.addRoomType(newType, newCapacity.toIntOrNull() ?: 0) { success ->
                newType = newRoomTypeAfterAttempt(newType, success)
            }
        }) { Text("Add room type") }
    }
}

@Composable
private fun BookingsScreen(viewModel: AdminViewModel, snapshot: PersistenceSnapshot) {
    var reason by rememberSaveable { mutableStateOf("staff cancellation") }

    LazyColumn(modifier = Modifier.fillMaxSize()) {
        item { Text("Bookings", style = MaterialTheme.typography.titleMedium) }
        items(snapshot.bookings, key = { it.reference }) { booking ->
            Card(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Text("${booking.reference} - ${booking.status}")
                    Text("${booking.checkIn} -> ${booking.checkOut}; ${booking.rooms} x ${booking.roomType}", style = MaterialTheme.typography.bodySmall)
                    Text(booking.guestName.orEmpty(), style = MaterialTheme.typography.bodySmall)
                    if (booking.status != BookingStatus.CANCELLED) {
                        OutlinedButton(onClick = { viewModel.cancelBooking(booking.reference, reason) }) {
                            Text("Cancel booking")
                        }
                    }
                }
            }
        }
        item {
            Spacer8()
            OutlinedTextField(reason, { reason = it }, label = { Text("Cancellation reason") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
            Text("Recent calls", style = MaterialTheme.typography.titleMedium)
        }
        items(snapshot.calls, key = { it.callId }) { call ->
            Text("${call.direction} ${call.phoneNumber.orEmpty()} - ${call.finalState.orEmpty()}", style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun LanguageScreen(viewModel: AdminViewModel, app: VoiceAgentApplication) {
    var selected by rememberSaveable { mutableStateOf(app.preferences.language) }
    Column {
        listOf("pl", "en").forEach { code ->
            val displayName = languageDisplayName(code)
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                RadioButton(
                    modifier = Modifier.semantics {
                        contentDescription = languageOptionLabel(displayName)
                    },
                    selected = selected == code,
                    onClick = { selected = code; viewModel.setLanguage(code) },
                )
                Text(displayName)
            }
        }
    }
}

@Composable
private fun ConversationScreen(viewModel: AdminViewModel, app: VoiceAgentApplication) {
    var attempts by rememberSaveable { mutableStateOf(app.preferences.conversationAttempts.toString()) }
    Column {
        OutlinedTextField(
            attempts,
            { attempts = it.filter(Char::isDigit).take(1) },
            label = { Text("Retries before human takeover (1-6)") },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
        )
        Spacer8()
        Button(onClick = { viewModel.setConversationAttempts(attempts.toIntOrNull() ?: 3) }) { Text("Apply dialogue settings") }
        Text("A booking is stored only after the caller explicitly confirms it.", style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun SttScreen(viewModel: AdminViewModel, app: VoiceAgentApplication) {
    var selected by rememberSaveable { mutableStateOf(app.preferences.sttEngine) }
    Column {
        listOf("vosk" to "Vosk (offline)", "disabled" to "Disabled").forEach { (code, label) ->
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                RadioButton(
                    modifier = Modifier.semantics { contentDescription = sttOptionLabel(label) },
                    selected = selected == code,
                    onClick = { selected = code; viewModel.setSttEngine(code) },
                )
                Text(label)
            }
        }
        Spacer8()
        Text("Only offline engines are available. Install a model in the Models tab.", style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun TtsScreen(viewModel: AdminViewModel, app: VoiceAgentApplication) {
    var provider by rememberSaveable { mutableStateOf(app.preferences.ttsProvider) }
    var fallback by rememberSaveable { mutableStateOf(app.preferences.ttsFallback) }
    var endpoint by rememberSaveable { mutableStateOf(app.preferences.lanTtsEndpoint) }
    var timeout by rememberSaveable { mutableStateOf(app.preferences.ttsTimeoutMs.toString()) }

    Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        listOf("recorded", "android", "lan", "sherpa", "silent").forEach { option ->
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                RadioButton(
                    modifier = Modifier.semantics { contentDescription = ttsProviderLabel(option) },
                    selected = provider == option,
                    onClick = { provider = option },
                )
                Text(option)
            }
        }
        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Switch(
                modifier = Modifier.semantics { contentDescription = ttsFallbackSwitchLabel() },
                checked = fallback,
                onCheckedChange = { fallback = it },
            )
            Text(" Fall back to local recordings")
        }
        OutlinedTextField(endpoint, { endpoint = it }, label = { Text("Optional LAN TTS URL") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
        OutlinedTextField(timeout, { timeout = it.filter(Char::isDigit) }, label = { Text("Synthesis timeout (ms)") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
        Spacer8()
        Button(onClick = { viewModel.setTts(provider, fallback, endpoint, timeout.toIntOrNull() ?: 8_000) }) { Text("Apply TTS settings") }
    }
}

@Composable
private fun ModelsScreen(viewModel: AdminViewModel, app: VoiceAgentApplication) {
    val progress by viewModel.modelProgress.collectAsStateWithLifecycle()
    Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        listOf("pl" to "Polish (Vosk small)", "en" to "English US (Vosk small)").forEach { (language, label) ->
            val progressText = progress[language]
            val installed = remember(language, progressText) {
                SpeechModelManager.isInstalled(app, language)
            }
            val failure = progressText?.takeIf { it.startsWith("failed:") }
            val downloading = progressText != null && failure == null &&
                progressText != "installed" && progressText != "Not installed"
            Card(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Text(label)
                    Text(
                        if (installed) "Installed" else (progressText ?: "Not installed"),
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = { viewModel.installModel(language) },
                            enabled = installAction(downloading, failure).enabled,
                        ) { Text("Install") }
                        OutlinedButton(onClick = { viewModel.deleteModel(language) }, enabled = installed) { Text("Delete") }
                    }
                }
            }
        }
        Text("Models are downloaded from alphacephei.com and stored app-private.", style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun DiagnosticsScreen(viewModel: AdminViewModel, app: VoiceAgentApplication) {
    val logs by viewModel.logs.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) {
        while (true) {
            viewModel.refreshLogs()
            delay(1_000)
        }
    }
    Column(modifier = Modifier.fillMaxSize()) {
        viewModel.statusLines().forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
        OutlinedButton(onClick = { viewModel.clearLog() }) { Text("Clear local log") }
        Text("Recent events", style = MaterialTheme.typography.titleMedium)
        LazyColumn(modifier = Modifier.fillMaxSize()) {
            items(logs, key = { it.seq }) { entry ->
                Text("[${entry.level}] ${entry.tag}: ${entry.message}", style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
private fun SecurityScreen(viewModel: AdminViewModel, app: VoiceAgentApplication) {
    var pin by remember { mutableStateOf("") }
    var biometric by remember { mutableStateOf(app.preferences.adminBiometricEnabled) }
    val biometricAvailable = remember {
        BiometricManager.from(app).canAuthenticate(
            BiometricManager.Authenticators.BIOMETRIC_STRONG,
        ) == BiometricManager.BIOMETRIC_SUCCESS
    }
    // The raw "enabled" flag is persisted as-is; only this derived value reflects reality.
    val pinConfigured = AdminGuard.isConfigured(app.preferences)

    Column {
        OutlinedTextField(
            pin,
            { pin = it.filter(Char::isDigit).take(8) },
            label = { Text("New admin PIN (4-8 digits)") },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.NumberPassword,
                imeAction = ImeAction.Done,
            ),
        )
        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Switch(
                modifier = Modifier.semantics { contentDescription = biometricSwitchLabel() },
                checked = effectiveBiometricEnabled(biometricAvailable, biometric, pinConfigured),
                onCheckedChange = { biometric = it },
                enabled = biometricAvailable,
            )
            Text(" Unlock with biometrics")
        }
        Text(
            biometricUnlockStatus(biometricAvailable, biometric, pinConfigured),
            style = MaterialTheme.typography.bodySmall,
        )
        Spacer8()
        Button(onClick = { viewModel.savePin(pin, biometric) }) { Text("Save PIN") }
        OutlinedButton(onClick = {
            val (clearedPin, clearedBiometric) = clearedSecurityFields()
            pin = clearedPin
            biometric = clearedBiometric
            viewModel.clearPin()
        }) { Text("Remove PIN protection") }
        Text("The PIN is stored locally as a salted SHA-256 digest.", style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun Spacer8() = androidx.compose.foundation.layout.Spacer(Modifier.height(8.dp))

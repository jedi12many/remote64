package com.remote64

import android.content.Context
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val C64Blue = Color(0xFF352879)
private val C64LightBlue = Color(0xFF6C5EB5)
private val C64Text = Color(0xFFB8B0F0)
private val C64Red = Color(0xFF9A3C3C)
private val C64Green = Color(0xFF8BD18B)

private val Mono = FontFamily.Monospace

private val C64Colors = darkColorScheme(
    primary = C64LightBlue,
    onPrimary = Color.White,
    background = C64Blue,
    onBackground = C64Text,
    surface = Color(0xFF2A1F63),
    onSurface = C64Text,
    error = C64Red,
    onError = Color.White,
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MaterialTheme(colorScheme = C64Colors) {
                App()
            }
        }
    }
}

private const val PREFS = "remote64"

@Composable
fun App() {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences(PREFS, Context.MODE_PRIVATE) }
    val holder = rememberSaveableStateHolder()
    // "remote", "settings" or "live"
    var screen by rememberSaveable { mutableStateOf("remote") }

    fun savedClient() =
        UltimateClient(prefs.getString("host", "") ?: "", prefs.getString("password", "") ?: "")

    when (screen) {
        "settings" -> {
            val client = remember { savedClient() }
            SettingsScreen(client, onBack = { screen = "remote" })
        }
        "live" -> {
            val client = remember { savedClient() }
            LiveScreen(client, onBack = { screen = "remote" })
        }
        else -> holder.SaveableStateProvider("remote") {
            RemoteScreen(
                onOpenSettings = { screen = "settings" },
                onOpenLive = { screen = "live" },
            )
        }
    }
}

@Composable
fun RemoteScreen(onOpenSettings: () -> Unit, onOpenLive: () -> Unit) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences(PREFS, Context.MODE_PRIVATE) }
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val haptics = LocalHapticFeedback.current

    var host by rememberSaveable { mutableStateOf(prefs.getString("host", "") ?: "") }
    var password by rememberSaveable { mutableStateOf(prefs.getString("password", "") ?: "") }
    var status by rememberSaveable { mutableStateOf<String?>(null) }
    var connected by rememberSaveable { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf<MachineCommand?>(null) }

    fun client() = UltimateClient(host, password)

    fun connect() {
        if (host.isBlank()) {
            scope.launch { snackbar.showSnackbar("Enter your C64U's IP address first") }
            return
        }
        prefs.edit().putString("host", host.trim()).putString("password", password).apply()
        busy = true
        scope.launch {
            val result = withContext(Dispatchers.IO) { client().info() }
            busy = false
            when (result) {
                is ApiResult.Ok -> {
                    connected = true
                    val i = result.value
                    status = listOf(i.product, "firmware ${i.firmware}", i.hostname)
                        .filter { it.isNotBlank() }.joinToString(" · ")
                }
                is ApiResult.Failed -> {
                    connected = false
                    status = result.message
                }
            }
        }
    }

    fun sendCommand(command: MachineCommand) {
        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        busy = true
        scope.launch {
            val result = withContext(Dispatchers.IO) { client().send(command) }
            busy = false
            val msg = when (result) {
                is ApiResult.Ok -> "${command.label} sent"
                is ApiResult.Failed -> "${command.label} failed: ${result.message}"
            }
            snackbar.showSnackbar(msg)
        }
    }

    Scaffold(
        containerColor = C64Blue,
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(C64Blue)
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(
                "**** REMOTE64 ****",
                fontFamily = Mono,
                fontWeight = FontWeight.Bold,
                fontSize = 22.sp,
                color = C64Text,
            )
            Text("READY.", fontFamily = Mono, color = C64Text)

            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(8.dp),
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedTextField(
                        value = host,
                        onValueChange = { host = it; connected = false },
                        label = { Text("C64U address (e.g. 192.168.1.64)") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Uri,
                            imeAction = ImeAction.Next,
                        ),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = password,
                        onValueChange = { password = it; connected = false },
                        label = { Text("Network password (optional)") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Password,
                            imeAction = ImeAction.Done,
                        ),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Button(
                        onClick = { connect() },
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text(if (connected) "Reconnect" else "Connect", fontFamily = Mono) }
                    status?.let {
                        Text(
                            (if (connected) "● " else "○ ") + it,
                            fontFamily = Mono,
                            fontSize = 13.sp,
                            color = if (connected) C64Green else Color(0xFFFF9C9C),
                        )
                    }
                }
            }

            CommandRow(MachineCommand.RESET, MachineCommand.REBOOT, !busy, ::sendCommand) { confirm = it }
            CommandRow(MachineCommand.PAUSE, MachineCommand.RESUME, !busy, ::sendCommand) { confirm = it }
            CommandRow(MachineCommand.MENU, MachineCommand.POWER_OFF, !busy, ::sendCommand) { confirm = it }

            fun openWithSavedAddress(open: () -> Unit) {
                if (host.isBlank()) {
                    scope.launch { snackbar.showSnackbar("Enter your C64U's IP address first") }
                } else {
                    prefs.edit().putString("host", host.trim()).putString("password", password).apply()
                    open()
                }
            }

            Button(
                onClick = { openWithSavedAddress(onOpenLive) },
                shape = RoundedCornerShape(8.dp),
                colors = ButtonDefaults.buttonColors(containerColor = C64LightBlue),
                modifier = Modifier.fillMaxWidth().height(64.dp),
            ) { Text("LIVE SCREEN", fontFamily = Mono, fontSize = 18.sp, fontWeight = FontWeight.Bold) }

            OutlinedButton(
                onClick = { openWithSavedAddress(onOpenSettings) },
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier.fillMaxWidth().height(56.dp),
            ) { Text("C64U SETTINGS", fontFamily = Mono, fontSize = 16.sp, color = C64Text) }

            Spacer(Modifier.height(8.dp))
            Text(
                "Turn on web remote control in the Ultimate menu's network settings for these to work.",
                fontSize = 12.sp,
                color = C64Text.copy(alpha = 0.7f),
            )
        }
    }

    confirm?.let { cmd ->
        AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text("${cmd.label}?") },
            text = {
                Text(
                    if (cmd == MachineCommand.POWER_OFF) "The C64U will switch off. You'll need to turn it back on by hand."
                    else "Anything running on the C64 will be lost."
                )
            },
            confirmButton = {
                TextButton(onClick = { confirm = null; sendCommand(cmd) }) { Text(cmd.label) }
            },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("Cancel") } },
        )
    }
}

/** Commands that wipe what's running ask first. */
private val needsConfirm = setOf(MachineCommand.REBOOT, MachineCommand.POWER_OFF)

@Composable
private fun CommandRow(
    left: MachineCommand,
    right: MachineCommand,
    enabled: Boolean,
    onRun: (MachineCommand) -> Unit,
    onConfirm: (MachineCommand) -> Unit,
) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
        for (cmd in listOf(left, right)) {
            val danger = cmd == MachineCommand.POWER_OFF
            Button(
                onClick = { if (cmd in needsConfirm) onConfirm(cmd) else onRun(cmd) },
                enabled = enabled,
                shape = RoundedCornerShape(8.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (danger) C64Red else C64LightBlue,
                ),
                modifier = Modifier.weight(1f).height(84.dp),
            ) {
                Text(cmd.label.uppercase(), fontFamily = Mono, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

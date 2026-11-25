package com.remote64

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val Blue = Color(0xFF352879)
private val LightBlue = Color(0xFF6C5EB5)
private val Ink = Color(0xFFB8B0F0)
private val Red = Color(0xFF9A3C3C)
private val Mono = FontFamily.Monospace

private enum class FlashAction(val title: String, val detail: String) {
    LOAD("Load saved settings?", "Replaces the current settings with the ones saved in flash. Unsaved changes are lost."),
    DEFAULTS("Factory defaults?", "Resets every setting to its factory default. Nothing is saved to flash until you tap Save."),
}

/** Browse and change the C64U's own configuration (the Ultimate menu's settings). */
@Composable
fun SettingsScreen(client: UltimateClient, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }

    var category by rememberSaveable { mutableStateOf<String?>(null) }
    var dirty by rememberSaveable { mutableStateOf(false) }
    var categories by remember { mutableStateOf<List<String>>(emptyList()) }
    var configItems by remember { mutableStateOf<List<ConfigItem>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var editing by remember { mutableStateOf<ConfigItem?>(null) }
    var flashAction by remember { mutableStateOf<FlashAction?>(null) }
    var reload by remember { mutableIntStateOf(0) }

    BackHandler { if (category != null) category = null else onBack() }

    LaunchedEffect(category, reload) {
        loading = true
        error = null
        val cat = category
        if (cat == null) {
            when (val r = withContext(Dispatchers.IO) { client.configCategories() }) {
                is ApiResult.Ok -> categories = r.value
                is ApiResult.Failed -> error = r.message
            }
        } else {
            when (val r = withContext(Dispatchers.IO) { client.configItems(cat) }) {
                is ApiResult.Ok -> configItems = r.value
                is ApiResult.Failed -> error = r.message
            }
        }
        loading = false
    }

    fun runFlash(label: String, call: () -> ApiResult<Unit>, after: () -> Unit) {
        scope.launch {
            loading = true
            val r = withContext(Dispatchers.IO) { call() }
            loading = false
            when (r) {
                is ApiResult.Ok -> { after(); reload++; snackbar.showSnackbar("$label done") }
                is ApiResult.Failed -> snackbar.showSnackbar("$label failed: ${r.message}")
            }
        }
    }

    fun applyValue(item: ConfigItem, value: Any) {
        val cat = category ?: return
        editing = null
        scope.launch {
            val r = withContext(Dispatchers.IO) { client.setConfig(cat, item.name, value) }
            when (r) {
                is ApiResult.Ok -> { dirty = true; reload++; snackbar.showSnackbar("${item.name} set to $value") }
                is ApiResult.Failed -> snackbar.showSnackbar(r.message)
            }
        }
    }

    Scaffold(containerColor = Blue, snackbarHost = { SnackbarHost(snackbar) }) { padding ->
        Column(
            Modifier.fillMaxSize().background(Blue).padding(padding).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { if (category != null) category = null else onBack() }) {
                    Text("< BACK", fontFamily = Mono, color = Ink)
                }
                Text(
                    (category ?: "Settings").uppercase(),
                    fontFamily = Mono, fontWeight = FontWeight.Bold, fontSize = 18.sp, color = Ink,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }

            if (dirty) {
                Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF4A3D99))) {
                    Row(
                        Modifier.fillMaxWidth().padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text("Changes are active but not saved.", color = Color.White, modifier = Modifier.weight(1f), fontSize = 13.sp)
                        Button(onClick = { runFlash("Save", client::saveConfigToFlash) { dirty = false } }, enabled = !loading) {
                            Text("SAVE", fontFamily = Mono)
                        }
                    }
                }
            }

            error?.let {
                Text(it, color = Color(0xFFFF9C9C), fontFamily = Mono, fontSize = 13.sp)
                OutlinedButton(onClick = { reload++ }) { Text("Retry") }
            }

            if (loading && error == null && (if (category == null) categories.isEmpty() else configItems.isEmpty())) {
                CircularProgressIndicator(color = Ink)
            }

            LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
                if (category == null) {
                    items(categories) { name ->
                        SettingRow(name, null) { configItems = emptyList(); category = name }
                    }
                } else {
                    items(configItems, key = { it.name }) { item ->
                        SettingRow(item.name, item.display) { editing = item }
                    }
                }
            }

            if (category == null) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(onClick = { flashAction = FlashAction.LOAD }, modifier = Modifier.weight(1f), enabled = !loading) {
                        Text("Load saved", color = Ink)
                    }
                    Button(
                        onClick = { flashAction = FlashAction.DEFAULTS },
                        modifier = Modifier.weight(1f),
                        enabled = !loading,
                        colors = ButtonDefaults.buttonColors(containerColor = Red),
                    ) { Text("Factory defaults") }
                }
            }
        }
    }

    editing?.let { item -> EditDialog(item, onDismiss = { editing = null }, onApply = { applyValue(item, it) }) }

    flashAction?.let { action ->
        AlertDialog(
            onDismissRequest = { flashAction = null },
            title = { Text(action.title) },
            text = { Text(action.detail) },
            confirmButton = {
                TextButton(onClick = {
                    flashAction = null
                    when (action) {
                        FlashAction.LOAD -> runFlash("Load saved", client::loadConfigFromFlash) { dirty = false }
                        FlashAction.DEFAULTS -> runFlash("Factory defaults", client::resetConfigToDefault) { dirty = true }
                    }
                }) { Text(if (action == FlashAction.LOAD) "Load" else "Reset") }
            },
            dismissButton = { TextButton(onClick = { flashAction = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun SettingRow(name: String, value: String?, onClick: () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 12.dp, horizontal = 4.dp),
    ) {
        Text(name, color = Color.White, fontSize = 16.sp)
        if (value != null) {
            Text(value.ifEmpty { "(empty)" }, color = Ink, fontFamily = Mono, fontSize = 13.sp)
        }
    }
    HorizontalDivider(color = LightBlue.copy(alpha = 0.4f))
}

@Composable
private fun EditDialog(item: ConfigItem, onDismiss: () -> Unit, onApply: (Any) -> Unit) {
    when (item.kind) {
        ConfigItem.Kind.CHOICE -> AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text(item.name) },
            text = {
                LazyColumn(Modifier.heightIn(max = 420.dp)) {
                    items(item.choices) { choice ->
                        Row(
                            Modifier.fillMaxWidth().clickable { onApply(choice) }.padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = choice == item.current, onClick = { onApply(choice) })
                            Text(choice)
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
        )

        ConfigItem.Kind.NUMBER -> {
            var text by remember(item) { mutableStateOf(item.display) }
            val number = text.trim().toIntOrNull()
            val inRange = number != null &&
                (item.min == null || number >= item.min) && (item.max == null || number <= item.max)
            AlertDialog(
                onDismissRequest = onDismiss,
                title = { Text(item.name) },
                text = {
                    OutlinedTextField(
                        value = text,
                        onValueChange = { text = it },
                        singleLine = true,
                        isError = !inRange,
                        supportingText = { if (item.min != null && item.max != null) Text("${item.min} to ${item.max}") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    )
                },
                confirmButton = {
                    TextButton(onClick = { number?.let(onApply) }, enabled = inRange) { Text("Set") }
                },
                dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
            )
        }

        ConfigItem.Kind.TEXT -> {
            var text by remember(item) { mutableStateOf(item.display) }
            AlertDialog(
                onDismissRequest = onDismiss,
                title = { Text(item.name) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(value = text, onValueChange = { text = it }, singleLine = true)
                        if (item.choices.isNotEmpty()) {
                            Text("Presets", fontSize = 12.sp)
                            LazyColumn(Modifier.heightIn(max = 240.dp)) {
                                items(item.choices) { preset ->
                                    Text(
                                        preset,
                                        Modifier.fillMaxWidth().clickable { text = preset }.padding(vertical = 8.dp),
                                        fontFamily = Mono,
                                    )
                                }
                            }
                        }
                    }
                },
                confirmButton = { TextButton(onClick = { onApply(text) }) { Text("Set") } },
                dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
            )
        }
    }
}

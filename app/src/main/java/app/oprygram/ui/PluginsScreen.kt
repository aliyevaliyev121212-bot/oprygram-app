package app.oprygram.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.oprygram.plugins.PluginInfo
import app.oprygram.plugins.PluginManager
import app.oprygram.plugins.PluginTestResult
import app.oprygram.session.SessionViewModel
import app.oprygram.ui.theme.CrimsonErr
import app.oprygram.ui.theme.EmeraldOk
import kotlinx.coroutines.launch

/** Экран управления Python-плагинами FocusGram (на базе встроенного интерпретатора Chaquopy). */
@Composable
fun PluginsScreen(vm: SessionViewModel, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var plugins by remember { mutableStateOf<List<PluginInfo>>(emptyList()) }
    var status by remember { mutableStateOf<String?>(null) }
    var isError by remember { mutableStateOf(false) }

    var editingName by remember { mutableStateOf<String?>(null) }
    var editingSource by remember { mutableStateOf("") }
    var showEditor by remember { mutableStateOf(false) }

    var testResult by remember { mutableStateOf<Pair<String, PluginTestResult>?>(null) }

    suspend fun reload() {
        runCatching { PluginManager.listPlugins(context) }.fold(
            onSuccess = { plugins = it },
            onFailure = { isError = true; status = it.message },
        )
    }

    LaunchedEffect(Unit) { reload() }

    val pyFilePicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            scope.launch {
                runCatching {
                    val picked = readPickedFile(context, uri)
                    val code = picked.bytes.toString(Charsets.UTF_8)
                    val savedName = PluginManager.savePlugin(context, picked.name, code)
                    PluginManager.setPluginEnabled(context, savedName, true)
                    savedName
                }.fold(
                    onSuccess = { isError = false; status = "Плагин $it установлен и включён"; reload() },
                    onFailure = { isError = true; status = it.message ?: "Ошибка импорта плагина" },
                )
            }
        }
    }

    Scaffold(
        topBar = {
            OpryGramTopBar(
                title = "Python-плагины",
                onBack = onBack,
                trailing = {
                    IconButton(onClick = {
                        editingName = "my_plugin.py"
                        editingSource = NEW_PLUGIN_TEMPLATE
                        showEditor = true
                    }) {
                        Icon(Icons.Filled.Add, contentDescription = "Создать плагин")
                    }
                    IconButton(onClick = { pyFilePicker.launch("*/*") }) {
                        Icon(Icons.Filled.UploadFile, contentDescription = "Импортировать .py")
                    }
                },
            )
        },
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SectionCard {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Движок Python (Chaquopy)", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        Text(
                            "Выполнение пользовательских .py-плагинов при отправке сообщений и команд (идея exteraGram).",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(checked = vm.pluginsEnabled, onCheckedChange = { vm.setPluginsEngine(it) })
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = { pyFilePicker.launch("*/*") },
                        modifier = Modifier.weight(1f),
                    ) { Text("Загрузить .py") }
                    Button(
                        onClick = {
                            editingName = "custom_plugin.py"
                            editingSource = NEW_PLUGIN_TEMPLATE
                            showEditor = true
                        },
                        modifier = Modifier.weight(1f),
                    ) { Text("Новый скрипт") }
                }
            }

            StatusBanner(status, isError = isError)

            if (plugins.isEmpty()) {
                SectionCard {
                    Text("Плагинов пока нет", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            } else {
                plugins.forEach { p ->
                    SectionCard {
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text("${p.name} v${p.version}", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                                Text(
                                    "${p.fileName} · автор: ${p.author}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                            Switch(
                                checked = p.enabled,
                                onCheckedChange = { en ->
                                    PluginManager.setPluginEnabled(context, p.fileName, en)
                                    scope.launch { reload() }
                                },
                            )
                        }
                        Text(p.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (p.error != null) {
                            Text(p.error, style = MaterialTheme.typography.labelSmall, color = CrimsonErr)
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = {
                                    scope.launch {
                                        val res = PluginManager.testPlugin(context, p.fileName, "/shrug Привет FocusGram")
                                        testResult = p.name to res
                                    }
                                },
                                modifier = Modifier.weight(1f),
                            ) {
                                Icon(Icons.Filled.PlayArrow, null, modifier = Modifier.padding(end = 4.dp))
                                Text("Запустить")
                            }
                            IconButton(onClick = {
                                scope.launch {
                                    editingName = p.fileName
                                    editingSource = PluginManager.readPluginSource(context, p.fileName)
                                    showEditor = true
                                }
                            }) {
                                Icon(Icons.Filled.Edit, contentDescription = "Редактировать")
                            }
                            IconButton(onClick = {
                                scope.launch {
                                    PluginManager.deletePlugin(context, p.fileName)
                                    isError = false
                                    status = "Удалён ${p.fileName}"
                                    reload()
                                }
                            }) {
                                Icon(Icons.Filled.Delete, contentDescription = "Удалить", tint = CrimsonErr)
                            }
                        }
                    }
                }
            }
        }
    }

    if (showEditor) {
        var nameField by remember(editingName) { mutableStateOf(editingName ?: "custom_plugin.py") }
        var codeField by remember(editingSource) { mutableStateOf(editingSource) }
        AlertDialog(
            onDismissRequest = { showEditor = false },
            title = { Text("Редактор Python-плагина") },
            text = {
                Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = nameField,
                        onValueChange = { nameField = it },
                        label = { Text("Имя файла (.py)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = codeField,
                        onValueChange = { codeField = it },
                        label = { Text("Python код") },
                        textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                        modifier = Modifier.fillMaxWidth().heightIn(min = 200.dp),
                    )
                }
            },
            confirmButton = {
                Button(
                    enabled = nameField.isNotBlank() && codeField.isNotBlank(),
                    onClick = {
                        scope.launch {
                            val saved = PluginManager.savePlugin(context, nameField, codeField)
                            PluginManager.setPluginEnabled(context, saved, true)
                            showEditor = false
                            isError = false
                            status = "Сохранён $saved"
                            reload()
                        }
                    },
                ) { Text("Сохранить") }
            },
            dismissButton = { TextButton(onClick = { showEditor = false }) { Text("Отмена") } },
        )
    }

    testResult?.let { (pluginName, res) ->
        AlertDialog(
            onDismissRequest = { testResult = null },
            title = { Text("Тест: $pluginName") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        if (res.ok) "Успешно выполнено в Python" else "Ошибка выполнения",
                        color = if (res.ok) EmeraldOk else CrimsonErr,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text("Результат хука: ${res.transformed}", style = MaterialTheme.typography.bodySmall)
                    if (res.output.isNotBlank()) {
                        Text("stdout:\n${res.output}", style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace)
                    }
                    if (!res.error.isNullOrBlank()) {
                        Text(res.error, style = MaterialTheme.typography.labelSmall, color = CrimsonErr, fontFamily = FontFamily.Monospace)
                    }
                }
            },
            confirmButton = { TextButton(onClick = { testResult = null }) { Text("OK") } },
        )
    }
}

private val NEW_PLUGIN_TEMPLATE = """
__plugin__ = {
    "name": "My FocusGram Plugin",
    "version": "1.0",
    "author": "You",
    "description": "Пользовательский скрипт обработки сообщений",
}

def on_load(ctx):
    print("Plugin started:", ctx)

def on_outgoing_message(text, chat_title):
    if text == "/ping":
        return "pong from Python!"
    return text
""".trimIndent() + "\n"

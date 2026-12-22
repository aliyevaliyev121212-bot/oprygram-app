package app.oprygram.plugins

import android.content.Context
import com.chaquo.python.Python
import com.chaquo.python.android.AndroidPlatform
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

@Serializable
data class PluginInfo(
    val fileName: String,
    val name: String,
    val version: String,
    val author: String,
    val description: String,
    val enabled: Boolean,
    val hasOutgoingHook: Boolean = false,
    val hasIncomingHook: Boolean = false,
    val error: String? = null,
)

@Serializable
data class PluginTestResult(
    val ok: Boolean,
    val output: String = "",
    val transformed: String = "",
    val error: String? = null,
)

@Serializable
private data class InspectJson(
    val ok: Boolean = true,
    val name: String = "",
    val version: String = "1.0",
    val author: String = "",
    val description: String = "",
    val hasOutgoingHook: Boolean = false,
    val hasIncomingHook: Boolean = false,
    val error: String? = null,
)

/**
 * Полноценный менеджер Python-плагинов FocusGram на базе Chaquopy (в духе exteraGram).
 * Загружает .py-скрипты из приватной директории приложения, проверяет метаданные и выполняет хуки сообщений.
 */
object PluginManager {
    private val json = Json { ignoreUnknownKeys = true }
    private const val PREF_ENABLED = "enabled_plugins"
    private const val PREF_INIT = "plugins_seeded_v1"

    private fun pluginsDir(context: Context): File =
        File(context.applicationContext.filesDir, "plugins").apply { mkdirs() }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences("oprygram_plugins", Context.MODE_PRIVATE)

    @Synchronized
    fun ensureStarted(context: Context): Python {
        if (!Python.isStarted()) {
            Python.start(AndroidPlatform(context.applicationContext))
        }
        seedDefaultsIfNeeded(context)
        return Python.getInstance()
    }

    private fun seedDefaultsIfNeeded(context: Context) {
        val p = prefs(context)
        if (p.getBoolean(PREF_INIT, false)) return
        val dir = pluginsDir(context)
        val shrugFile = File(dir, "quick_commands.py")
        if (!shrugFile.exists()) {
            shrugFile.writeText(DEFAULT_COMMANDS_PLUGIN)
        }
        val quoteFile = File(dir, "text_formatter.py")
        if (!quoteFile.exists()) {
            quoteFile.writeText(DEFAULT_FORMATTER_PLUGIN)
        }
        p.edit()
            .putStringSet(PREF_ENABLED, setOf("quick_commands.py"))
            .putBoolean(PREF_INIT, true)
            .apply()
    }

    fun getEnabledSet(context: Context): Set<String> =
        prefs(context).getStringSet(PREF_ENABLED, emptySet())?.toSet() ?: emptySet()

    fun setPluginEnabled(context: Context, fileName: String, enabled: Boolean) {
        val next = getEnabledSet(context).toMutableSet()
        if (enabled) next.add(fileName) else next.remove(fileName)
        prefs(context).edit().putStringSet(PREF_ENABLED, next).apply()
    }

    suspend fun listPlugins(context: Context): List<PluginInfo> = withContext(Dispatchers.IO) {
        val py = ensureStarted(context)
        val runtime = py.getModule("oprygram_plugin_runtime")
        val enabled = getEnabledSet(context)
        val files = pluginsDir(context).listFiles { f -> f.isFile && f.name.endsWith(".py") }
            ?.sortedBy { it.name }
            .orEmpty()
        files.map { f ->
            val raw = runCatching {
                runtime.callAttr("inspect_plugin", f.absolutePath).toString()
            }.getOrElse { e ->
                json.encodeToString(InspectJson(ok = false, name = f.name, error = e.message))
            }
            val parsed = runCatching { json.decodeFromString<InspectJson>(raw) }
                .getOrElse { InspectJson(ok = false, name = f.name, error = it.message) }
            PluginInfo(
                fileName = f.name,
                name = parsed.name.ifBlank { f.name },
                version = parsed.version,
                author = parsed.author,
                description = parsed.description,
                enabled = f.name in enabled,
                hasOutgoingHook = parsed.hasOutgoingHook,
                hasIncomingHook = parsed.hasIncomingHook,
                error = parsed.error,
            )
        }
    }

    suspend fun readPluginSource(context: Context, fileName: String): String = withContext(Dispatchers.IO) {
        val safe = sanitizeFileName(fileName)
        val file = File(pluginsDir(context), safe)
        if (file.isFile) file.readText() else ""
    }

    suspend fun savePlugin(context: Context, rawFileName: String, source: String): String = withContext(Dispatchers.IO) {
        ensureStarted(context)
        val safe = sanitizeFileName(rawFileName)
        File(pluginsDir(context), safe).writeText(source)
        safe
    }

    suspend fun deletePlugin(context: Context, fileName: String) = withContext(Dispatchers.IO) {
        val safe = sanitizeFileName(fileName)
        File(pluginsDir(context), safe).delete()
        setPluginEnabled(context, safe, false)
    }

    suspend fun testPlugin(context: Context, fileName: String, sampleText: String): PluginTestResult =
        withContext(Dispatchers.IO) {
            val py = ensureStarted(context)
            val runtime = py.getModule("oprygram_plugin_runtime")
            val file = File(pluginsDir(context), sanitizeFileName(fileName))
            if (!file.isFile) {
                return@withContext PluginTestResult(ok = false, error = "Файл плагина не найден")
            }
            val raw = runCatching {
                runtime.callAttr("test_plugin", file.absolutePath, sampleText).toString()
            }.getOrElse { e ->
                return@withContext PluginTestResult(ok = false, error = e.message)
            }
            runCatching { json.decodeFromString<PluginTestResult>(raw) }
                .getOrElse { PluginTestResult(ok = false, error = it.message) }
        }

    suspend fun transformOutgoing(
        context: Context,
        pluginsEngineEnabled: Boolean,
        text: String,
        chatTitle: String,
    ): String {
        if (!pluginsEngineEnabled || text.isBlank()) return text
        val enabled = getEnabledSet(context)
        if (enabled.isEmpty()) return text
        return withContext(Dispatchers.IO) {
            runCatching {
                val py = ensureStarted(context)
                val runtime = py.getModule("oprygram_plugin_runtime")
                val dir = pluginsDir(context)
                val paths = enabled.sorted().map { File(dir, it).absolutePath }
                runtime.callAttr("apply_outgoing", json.encodeToString(paths), text, chatTitle).toString()
            }.getOrDefault(text)
        }
    }

    private fun sanitizeFileName(raw: String): String {
        val clean = raw.trim().replace(Regex("[^a-zA-Z0-9._-]"), "_")
        val withExt = if (clean.endsWith(".py")) clean else "$clean.py"
        return withExt.ifBlank { "custom_plugin.py" }
    }

    private val DEFAULT_COMMANDS_PLUGIN = """
        __plugin__ = {
            "name": "Quick Commands",
            "version": "1.0",
            "author": "FocusGram",
            "description": "Быстрые текстовые команды /shrug, /tableflip, /lenny в чатах",
        }

        def on_load(ctx):
            print("Quick Commands loaded in", ctx.get("app"))

        def on_outgoing_message(text, chat_title):
            replacements = {
                "/shrug": "¯\\_(ツ)_/¯",
                "/tableflip": "(╯°□°)╯︵ ┻━┻",
                "/unflip": "┬─┬ ノ( ゜-゜ノ)",
                "/lenny": "( ͡° ͜ʖ ͡°)",
            }
            for cmd, val in replacements.items():
                if text == cmd:
                    return val
                if text.startswith(cmd + " "):
                    return text[len(cmd) + 1:] + " " + val
            return text
    """.trimIndent() + "\n"

    private val DEFAULT_FORMATTER_PLUGIN = """
        __plugin__ = {
            "name": "Text Formatter",
            "version": "1.0",
            "author": "FocusGram",
            "description": "Команда /upper <текст> и /spoiler <текст> перед отправкой",
        }

        def on_outgoing_message(text, chat_title):
            if text.startswith("/upper "):
                return text[7:].upper()
            if text.startswith("/spoiler "):
                return "||" + text[9:] + "||"
            return text
    """.trimIndent() + "\n"
}

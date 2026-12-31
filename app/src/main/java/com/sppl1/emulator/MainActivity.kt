
package com.sppl1.emulator

import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.provider.DocumentsContract
import android.view.MotionEvent
import android.view.KeyEvent
import android.view.InputDevice
import android.view.Surface
import android.view.TextureView
import android.graphics.SurfaceTexture
import android.content.pm.ActivityInfo
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.IntOffset
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInteropFilter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.delay
import java.io.File
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import kotlin.math.roundToInt
import org.json.JSONArray

private val Background = Color(0xFF090B16)
private val Panel = Color(0xFF171B2B)
private val Purple = Color(0xFF7957FF)
private val White = Color(0xFFF4F4FF)
private val ButtonColor = Color(0xFF292F49)

private val screenRatios = listOf(
    "Original", "4:3", "16:9", "16:10", "Esticar"
)

private object Pad {
    const val B = 0
    const val Y = 1
    const val SELECT = 2
    const val START = 3
    const val UP = 4
    const val DOWN = 5
    const val LEFT = 6
    const val RIGHT = 7
    const val A = 8
    const val X = 9
    const val L = 10
    const val R = 11
    const val L2 = 12
    const val R2 = 13
    const val L3 = 14
    const val R3 = 15
}

class MainActivity : ComponentActivity() {

    companion object {
        init {
            System.loadLibrary("sppl1")
        }
    }

    external fun nativeGetVersion(): String
    external fun nativeGetVideoGeometry(): IntArray
    external fun nativeGetVideoDiagnostics(): IntArray

    external fun nativeSetDirectories(
        system: String,
        saves: String,
        games: String
    ): String

    external fun nativeSetSurface(surface: Surface?): String
    external fun nativeLoadCore(path: String): String
    external fun nativeLoadGame(path: String): String

    external fun nativeSetButtonState(
        button: Int,
        pressed: Boolean
    )

    private fun controllerButton(keyCode: Int): Int = when (keyCode) {
        KeyEvent.KEYCODE_BUTTON_A -> Pad.B
        KeyEvent.KEYCODE_BUTTON_B -> Pad.A
        KeyEvent.KEYCODE_BUTTON_X -> Pad.Y
        KeyEvent.KEYCODE_BUTTON_Y -> Pad.X
        KeyEvent.KEYCODE_BUTTON_L1 -> Pad.L
        KeyEvent.KEYCODE_BUTTON_R1 -> Pad.R
        KeyEvent.KEYCODE_BUTTON_L2 -> Pad.L2
        KeyEvent.KEYCODE_BUTTON_R2 -> Pad.R2
        KeyEvent.KEYCODE_BUTTON_THUMBL -> Pad.L3
        KeyEvent.KEYCODE_BUTTON_THUMBR -> Pad.R3
        KeyEvent.KEYCODE_BUTTON_START -> Pad.START
        KeyEvent.KEYCODE_BUTTON_SELECT -> Pad.SELECT
        KeyEvent.KEYCODE_DPAD_UP -> Pad.UP
        KeyEvent.KEYCODE_DPAD_DOWN -> Pad.DOWN
        KeyEvent.KEYCODE_DPAD_LEFT -> Pad.LEFT
        KeyEvent.KEYCODE_DPAD_RIGHT -> Pad.RIGHT
        else -> -1
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val button = controllerButton(event.keyCode)
        if (button >= 0 &&
            (event.source and InputDevice.SOURCE_GAMEPAD == InputDevice.SOURCE_GAMEPAD ||
             event.source and InputDevice.SOURCE_JOYSTICK == InputDevice.SOURCE_JOYSTICK)) {
            if (event.action == KeyEvent.ACTION_DOWN || event.action == KeyEvent.ACTION_UP) {
                nativeSetButtonState(button, event.action == KeyEvent.ACTION_DOWN)
            }
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean {
        val joystick = event.source and InputDevice.SOURCE_JOYSTICK == InputDevice.SOURCE_JOYSTICK
        if (joystick && event.action == MotionEvent.ACTION_MOVE) {
            val x = event.getAxisValue(MotionEvent.AXIS_X)
            val y = event.getAxisValue(MotionEvent.AXIS_Y)
            val hatX = event.getAxisValue(MotionEvent.AXIS_HAT_X)
            val hatY = event.getAxisValue(MotionEvent.AXIS_HAT_Y)
            val horizontal = if (kotlin.math.abs(hatX) > 0.5f) hatX else x
            val vertical = if (kotlin.math.abs(hatY) > 0.5f) hatY else y

            nativeSetButtonState(Pad.LEFT, horizontal < -0.5f)
            nativeSetButtonState(Pad.RIGHT, horizontal > 0.5f)
            nativeSetButtonState(Pad.UP, vertical < -0.5f)
            nativeSetButtonState(Pad.DOWN, vertical > 0.5f)
            return true
        }
        return super.dispatchGenericMotionEvent(event)
    }

    external fun nativeSetEmulationPaused(paused: Boolean)
    external fun nativeSetEmulationSpeed(speed: Float)
    external fun nativeSaveState(path: String): String
    external fun nativeLoadState(path: String): String
    external fun nativeSetCheat(index: Int, enabled: Boolean, code: String)
    external fun nativeResetCheats()
    external fun nativeSetCoreOption(key: String, value: String): Boolean
    external fun nativeStopGame(): String
    external fun nativeFlushSaveRam(): String

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val systemDirectory = File(filesDir, "system").apply { mkdirs() }
        val savesDirectory = File(filesDir, "saves").apply { mkdirs() }
        val gamesDirectory = File(filesDir, "games").apply { mkdirs() }
        File(filesDir, "states").mkdirs()

        val directoriesStatus = nativeSetDirectories(
            systemDirectory.absolutePath,
            savesDirectory.absolutePath,
            gamesDirectory.absolutePath
        )

        val engineVersion = nativeGetVersion()

        val coreStatus = if (
            directoriesStatus.startsWith("Diretórios")
        ) {
            nativeLoadCore(
                applicationInfo.nativeLibraryDir + "/libretro.so"
            )
        } else {
            directoriesStatus
        }

        setContent {
            SPPL1App(
                activity = this,
                engineVersion = engineVersion,
                coreStatus = coreStatus,
                loadGame = ::nativeLoadGame,
                setSurface = ::nativeSetSurface,
                setButton = ::nativeSetButtonState,
                setPaused = ::nativeSetEmulationPaused,
                setEmulationSpeed = ::nativeSetEmulationSpeed,
                stopGame = ::nativeStopGame,
                getVideoGeometry = ::nativeGetVideoGeometry,
                getVideoDiagnostics = ::nativeGetVideoDiagnostics,
                saveState = ::nativeSaveState,
                loadState = ::nativeLoadState,
                setCheat = ::nativeSetCheat,
                resetCheats = ::nativeResetCheats,
                setCoreOption = ::nativeSetCoreOption
            )
        }
    }

    override fun onStop() {
        // Grava o cartão de memória também quando o app vai para segundo plano.
        try { nativeFlushSaveRam() } catch (_: Exception) { }
        super.onStop()
    }

    override fun onDestroy() {
        // Descarrega o jogo antes de destruir a Activity para o núcleo
        // poder gravar os dados pendentes do cartão de memória virtual.
        for (button in 0..15) {
            nativeSetButtonState(button, false)
        }
        try {
            nativeSetEmulationSpeed(1f)
            nativeSetEmulationPaused(false)
            nativeStopGame()
        } catch (_: Exception) {
            // O núcleo pode já ter sido encerrado pelo sistema.
        }
        nativeSetSurface(null)
        super.onDestroy()
    }
}

private data class GameEntry(
    val file: File,
    val title: String
)

private data class AutoCheat(
    val index: Int,
    val description: String,
    val code: String,
    val source: String
)

private data class CheatSearchResult(
    val identity: String,
    val cheats: List<AutoCheat>,
    val message: String
)

private fun discDataFile(gameFile: File): File? {
    if (!gameFile.extension.equals("cue", true)) return gameFile
    return try {
        val line = gameFile.readLines().firstOrNull {
            it.trim().startsWith("FILE", true)
        } ?: return null
        val match = Regex("""(?i)^\s*FILE\s+(?:"([^"]+)"|(.+?))\s+(?:BINARY|MOTOROLA|WAVE|MP3|AIFF)\s*$""").find(line)
            ?: return null
        val name = match.groupValues[1].ifBlank { match.groupValues[2].trim() }
        File(gameFile.parentFile, name).takeIf { it.isFile }
    } catch (_: Exception) {
        null
    }
}

private fun identifyPs1Serial(gameFile: File): String? {
    val dataFile = discDataFile(gameFile) ?: return null
    if (!dataFile.isFile || dataFile.extension.lowercase(Locale.ROOT) in setOf("chd", "pbp", "m3u")) return null
    val serialPattern = Regex("""(?i)(SCUS|SLUS|SLES|SCES|SLPS|SLPM|SCPS|PAPX)[_-]?(\d{3,5})(?:[._-](\d{2}))?""")
    return try {
        RandomAccessFile(dataFile, "r").use { input ->
            val buffer = ByteArray(1024 * 1024)
            var carry = ""
            var found: String? = null
            while (found == null) {
                val count = input.read(buffer)
                if (count <= 0) break
                val chunk = carry + String(buffer, 0, count, Charsets.ISO_8859_1)
                val bootAt = chunk.indexOf("BOOT", ignoreCase = true)
                val bootMatch = if (bootAt >= 0) {
                    serialPattern.find(chunk.substring(bootAt, minOf(chunk.length, bootAt + 320)))
                } else null
                val match = bootMatch ?: serialPattern.find(chunk)
                if (match != null) {
                    val digits = match.groupValues[2] + match.groupValues[3]
                    found = match.groupValues[1].uppercase(Locale.ROOT) + "-" + digits
                }
                carry = chunk.takeLast(160)
            }
            found
        }
    } catch (_: Exception) {
        null
    }
}

private fun cheatRegion(serial: String?): String? {
    val prefix = serial?.substringBefore('-')?.uppercase(Locale.ROOT) ?: return null
    return when (prefix) {
        "SCUS", "SLUS" -> "USA"
        "SCES", "SLES" -> "Europe"
        "SLPS", "SLPM", "SCPS" -> "Japan"
        "PAPX" -> "Japan"
        else -> null
    }
}

private fun normalizeCheatTitle(value: String): String {
    return value.substringBeforeLast('.', value)
        .replace(Regex("""\([^)]*\)|\[[^]]*]"""), " ")
        .lowercase(Locale.ROOT)
        .replace(Regex("[^a-z0-9]"), "")
}

private fun httpText(url: String): String {
    val connection = (URL(url).openConnection() as HttpURLConnection)
    connection.connectTimeout = 12000
    connection.readTimeout = 18000
    connection.setRequestProperty("User-Agent", "SPPL1-Android")
    connection.setRequestProperty("Accept", "application/vnd.github+json")
    return try {
        connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
    } finally {
        connection.disconnect()
    }
}

private fun loadCheatCatalog(context: Context): JSONArray {
    val cache = File(context.filesDir, "cheats/ps1-cheat-index.json")
    if (cache.isFile && System.currentTimeMillis() - cache.lastModified() < 24L * 60L * 60L * 1000L) {
        return JSONArray(cache.readText())
    }
    val entries = JSONArray()
    var page = 1
    while (page <= 80) {
        val json = JSONArray(httpText(
            "https://api.github.com/repos/libretro/libretro-database/contents/cht/Sony%20-%20PlayStation?per_page=100&page=" + page
        ))
        if (json.length() == 0) break
        for (i in 0 until json.length()) {
            val item = json.optJSONObject(i) ?: continue
            if (item.optString("name").endsWith(".cht", true)) {
                val row = org.json.JSONObject()
                row.put("name", item.optString("name"))
                row.put("url", item.optString("download_url"))
                entries.put(row)
            }
        }
        if (json.length() < 100) break
        page++
    }
    cache.parentFile?.mkdirs()
    cache.writeText(entries.toString())
    return entries
}

private fun parseCheatFile(text: String, source: String, firstIndex: Int): List<AutoCheat> {
    val count = Regex("""(?m)^\s*cheats\s*=\s*(\d+)""").find(text)
        ?.groupValues?.get(1)?.toIntOrNull() ?: 0
    val result = mutableListOf<AutoCheat>()
    for (i in 0 until count.coerceAtMost(500)) {
        val desc = Regex("""(?m)^\s*cheat${i}_desc\s*=\s*"([^"]*)"\s*$""")
            .find(text)?.groupValues?.get(1)
        val code = Regex("""(?m)^\s*cheat${i}_code\s*=\s*"([^"]*)"\s*$""")
            .find(text)?.groupValues?.get(1)
        if (!desc.isNullOrBlank() && !code.isNullOrBlank()) {
            result.add(AutoCheat(firstIndex + result.size, desc, code, source))
        }
    }
    return result
}

private fun searchAutomaticCheats(context: Context, gameFile: File, gameTitle: String): CheatSearchResult {
    val serial = identifyPs1Serial(gameFile)
    val region = cheatRegion(serial)
    val identity = if (serial != null) {
        "Serial: " + serial + (region?.let { " • " + it } ?: "")
    } else {
        "Serial não identificado • região não confirmada"
    }
    return try {
        val titleKey = normalizeCheatTitle(gameTitle)
        if (titleKey.length < 4) {
            return CheatSearchResult(identity, emptyList(), "Nome do arquivo insuficiente para localizar cheats. Renomeie o jogo com o título.")
        }
        val catalog = loadCheatCatalog(context)
        val candidates = mutableListOf<Pair<String, String>>()
        for (i in 0 until catalog.length()) {
            val item = catalog.optJSONObject(i) ?: continue
            val name = item.optString("name")
            val base = normalizeCheatTitle(name)
            val titleMatch = base.startsWith(titleKey) || titleKey.startsWith(base.take( maxOf(4, minOf(base.length, titleKey.length)) ))
            if (!titleMatch) continue
            val lower = name.lowercase(Locale.ROOT)
            if (region != null) {
                val regionMatch = when (region) {
                    "USA" -> lower.contains("(usa)") || lower.contains("(north america)")
                    "Europe" -> lower.contains("(europe)") || lower.contains("(uk)") || lower.contains("(germany)") || lower.contains("(spain)") || lower.contains("(france)") || lower.contains("(italy)")
                    "Japan" -> lower.contains("(japan)")
                    else -> false
                }
                if (!regionMatch) continue
            }
            candidates.add(name to item.optString("url"))
        }
        if (candidates.isEmpty()) {
            val detail = if (region == null) "região não confirmada" else "região " + region
            return CheatSearchResult(identity, emptyList(), "Nenhum pacote encontrado para esse título e " + detail + ".")
        }
        val cheats = mutableListOf<AutoCheat>()
        for ((name, url) in candidates.take(8)) {
            if (url.isBlank()) continue
            val downloaded = httpText(url)
            cheats.addAll(parseCheatFile(downloaded, name, cheats.size))
        }
        CheatSearchResult(identity, cheats, if (cheats.isEmpty()) "Arquivos encontrados, mas sem códigos compatíveis para importar." else candidates.size.toString() + " pacote(s) da região correspondente • " + cheats.size + " cheats encontrados.")
    } catch (error: Exception) {
        CheatSearchResult(identity, emptyList(), "Falha ao consultar a base online: " + (error.message ?: "erro de rede"))
    }
}

private data class TreeItem(
    val id: String,
    val name: String,
    val mime: String
)

private fun safeFileName(name: String): String {
    val cleaned = name
        .replace("/", "_")
        .replace("\\", "_")
        .replace("\u0000", "_")
        .trim()

    return when (cleaned) {
        "", ".", ".." -> "arquivo"
        else -> cleaned
    }
}

private fun copySelectedTree(
    context: Context,
    treeUri: Uri,
    destination: File
): Int {
    val resolver = context.contentResolver
    val rootId = DocumentsContract.getTreeDocumentId(treeUri)
    var copiedFiles = 0

    fun copyDirectory(documentId: String, target: File) {
        target.mkdirs()

        val childrenUri =
            DocumentsContract.buildChildDocumentsUriUsingTree(
                treeUri,
                documentId
            )

        val items = mutableListOf<TreeItem>()

        resolver.query(
            childrenUri,
            arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE
            ),
            null,
            null,
            null
        )?.use { cursor ->
            val idColumn = cursor.getColumnIndex(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID
            )
            val nameColumn = cursor.getColumnIndex(
                DocumentsContract.Document.COLUMN_DISPLAY_NAME
            )
            val mimeColumn = cursor.getColumnIndex(
                DocumentsContract.Document.COLUMN_MIME_TYPE
            )

            while (cursor.moveToNext()) {
                if (idColumn >= 0 && nameColumn >= 0 && mimeColumn >= 0) {
                    items.add(
                        TreeItem(
                            cursor.getString(idColumn),
                            cursor.getString(nameColumn) ?: "arquivo",
                            cursor.getString(mimeColumn) ?: ""
                        )
                    )
                }
            }
        }

        for (item in items) {
            val name = safeFileName(item.name)
            val output = File(target, name)

            if (
                item.mime == DocumentsContract.Document.MIME_TYPE_DIR
            ) {
                copyDirectory(item.id, output)
            } else {
                val documentUri =
                    DocumentsContract.buildDocumentUriUsingTree(
                        treeUri,
                        item.id
                    )

                resolver.openInputStream(documentUri)?.use { input ->
                    output.outputStream().use { stream ->
                        input.copyTo(stream)
                    }
                    copiedFiles++
                }
            }
        }
    }

    copyDirectory(rootId, destination)
    return copiedFiles
}

private fun scanGames(directory: File): List<GameEntry> {
    val supportedStandalone = setOf("iso", "chd", "pbp", "bin", "img", "mdf")
    val allFiles = directory.walkTopDown()
        .filter { it.isFile }
        .toList()

    fun canonical(file: File): String = try {
        file.canonicalPath
    } catch (_: Exception) {
        file.absolutePath
    }

    fun resolve(parent: File?, reference: String): File? {
        if (parent == null || reference.isBlank()) return null
        val cleaned = reference.trim().trim('"').replace('\\', File.separatorChar)
        val candidate = File(parent, cleaned)
        return candidate.takeIf { it.isFile && it.length() > 0L }
    }

    val cueReferenced = mutableSetOf<String>()
    val playlistReferenced = mutableSetOf<String>()
    val validCueFiles = mutableListOf<File>()
    val validPlaylists = mutableListOf<File>()

    // Um CUE só entra na biblioteca se apontar para pelo menos uma faixa existente.
    allFiles.filter { it.extension.equals("cue", true) }.forEach { cue ->
        val tracks = mutableListOf<File>()
        try {
            cue.forEachLine { line ->
                val match = Regex(
                    """(?i)^\s*FILE\s+(?:"([^"]+)"|(.+?))\s+(?:BINARY|MOTOROLA|WAVE|MP3|AIFF)\s*$"""
                ).find(line)
                val reference = match?.groupValues?.let {
                    it.getOrNull(1)?.takeIf(String::isNotBlank)
                        ?: it.getOrNull(2)?.trim()
                }
                if (!reference.isNullOrBlank()) {
                    resolve(cue.parentFile, reference)?.let { tracks.add(it) }
                }
            }
        } catch (_: Exception) {
            // Arquivo CUE ilegível não é tratado como jogo.
        }
        if (tracks.isNotEmpty()) {
            validCueFiles.add(cue)
            tracks.forEach { cueReferenced.add(canonical(it)) }
        }
    }

    // Uma playlist M3U só agrupa discos quando suas referências existem.
    allFiles.filter { it.extension.equals("m3u", true) }.forEach { playlist ->
        val discs = mutableListOf<File>()
        try {
            playlist.forEachLine { line ->
                val reference = line.trim()
                if (reference.isNotEmpty() && !reference.startsWith("#")) {
                    resolve(playlist.parentFile, reference)?.let { discs.add(it) }
                }
            }
        } catch (_: Exception) {
            // Playlist ilegível será ignorada.
        }
        if (discs.isNotEmpty()) {
            validPlaylists.add(playlist)
            discs.forEach { playlistReferenced.add(canonical(it)) }
        }
    }

    val ccdFiles = allFiles.filter { it.extension.equals("ccd", true) }
    val ccdImages = ccdFiles.mapNotNull { ccd ->
        File(ccd.parentFile, ccd.nameWithoutExtension + ".img")
            .takeIf { it.isFile }
            ?.let(::canonical)
    }.toSet()

    return buildList {
        validPlaylists.forEach { playlist ->
            add(GameEntry(playlist, playlist.nameWithoutExtension))
        }

        validCueFiles
            .filter { canonical(it) !in playlistReferenced }
            .forEach { cue ->
                add(GameEntry(cue, cue.nameWithoutExtension))
            }

        ccdFiles
            .filter { ccd ->
                File(ccd.parentFile, ccd.nameWithoutExtension + ".img").isFile &&
                    canonical(ccd) !in playlistReferenced
            }
            .forEach { ccd ->
                add(GameEntry(ccd, ccd.nameWithoutExtension))
            }

        allFiles.forEach { file ->
            val extension = file.extension.lowercase(Locale.ROOT)
            val path = canonical(file)

            if (extension !in supportedStandalone) return@forEach
            if (path in cueReferenced || path in playlistReferenced) return@forEach
            if (extension == "img" && path in ccdImages) return@forEach
            // Ignora arquivos vazios ou pequenos demais para serem discos de PS1.
            if (file.length() < 128L * 1024L) return@forEach

            add(GameEntry(file, file.nameWithoutExtension.ifBlank { file.name }))
        }
    }.distinctBy { canonical(it.file) }
        .sortedBy { it.title.lowercase(Locale.ROOT) }
}
private data class ControlSpec(
    val label: String,
    val id: Int,
    val x: Float,
    val y: Float,
    val small: Boolean = false
)

private val defaultControlSpecs = listOf(
    ControlSpec("L1", Pad.L, 0.075f, 0.55f, true),
    ControlSpec("L2", Pad.L2, 0.175f, 0.55f, true),
    ControlSpec("↑", Pad.UP, 0.125f, 0.70f),
    ControlSpec("←", Pad.LEFT, 0.055f, 0.82f),
    ControlSpec("↓", Pad.DOWN, 0.125f, 0.92f),
    ControlSpec("→", Pad.RIGHT, 0.195f, 0.82f),
    ControlSpec("L3", Pad.L3, 0.245f, 0.92f, true),
    ControlSpec("R2", Pad.R2, 0.775f, 0.55f, true),
    ControlSpec("R1", Pad.R, 0.885f, 0.55f, true),
    ControlSpec("△", Pad.X, 0.885f, 0.69f),
    ControlSpec("○", Pad.A, 0.945f, 0.81f),
    ControlSpec("□", Pad.Y, 0.815f, 0.81f),
    ControlSpec("✕", Pad.B, 0.885f, 0.93f),
    ControlSpec("R3", Pad.R3, 0.755f, 0.93f, true),
    ControlSpec("SELECT", Pad.SELECT, 0.425f, 0.93f, true),
    ControlSpec("START", Pad.START, 0.555f, 0.93f, true)
)

private fun defaultControlPositions(): Map<Int, Pair<Float, Float>> =
    defaultControlSpecs.associate { it.id to (it.x to it.y) }

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun VirtualButton(
    label: String,
    buttonId: Int,
    setButton: (Int, Boolean) -> Unit,
    size: Int,
    opacity: Float,
    modifier: Modifier = Modifier,
    editMode: Boolean = false,
    onDrag: (Float, Float) -> Unit = { _, _ -> }
) {
    var pressed by remember { mutableStateOf(false) }
    val latestOnDrag by rememberUpdatedState(onDrag)

    val touchModifier = if (editMode) {
        Modifier.pointerInput(buttonId, editMode) {
            detectDragGestures { change, dragAmount ->
                change.consume()
                latestOnDrag(dragAmount.x, dragAmount.y)
            }
        }
    } else {
        Modifier.pointerInteropFilter { event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN,
                MotionEvent.ACTION_POINTER_DOWN -> {
                    if (!pressed) {
                        pressed = true
                        setButton(buttonId, true)
                    }
                    true
                }
                MotionEvent.ACTION_UP,
                MotionEvent.ACTION_POINTER_UP,
                MotionEvent.ACTION_CANCEL -> {
                    if (pressed) {
                        pressed = false
                        setButton(buttonId, false)
                    }
                    true
                }
                else -> true
            }
        }
    }

    Box(
        modifier = modifier
            .size(size.dp)
            .background(
                if (editMode) Purple.copy(alpha = 0.9f * opacity)
                else if (pressed) Purple.copy(alpha = 0.88f * opacity)
                else ButtonColor.copy(alpha = 0.62f * opacity),
                CircleShape
            )
            .then(touchModifier),
        contentAlignment = Alignment.Center
    ) {
        if (label == "START") {
            Icon(Icons.Default.PlayArrow, contentDescription = "Start", tint = White.copy(alpha = 0.65f + 0.35f * opacity), modifier = Modifier.size(21.dp))
        } else if (label == "SELECT") {
            Icon(Icons.Default.MoreHoriz, contentDescription = "Select", tint = White.copy(alpha = 0.65f + 0.35f * opacity), modifier = Modifier.size(21.dp))
        } else {
            Text(label, color = White.copy(alpha = 0.65f + 0.35f * opacity), fontSize = if (size < 55) 12.sp else 17.sp)
        }
    }
}

@Composable
private fun GameplayControls(
    modifier: Modifier = Modifier,
    setButton: (Int, Boolean) -> Unit,
    positions: Map<Int, Pair<Float, Float>>,
    controlSize: Int,
    editMode: Boolean,
    opacity: Float,
    visible: Boolean,
    onPositionChange: (Int, Float, Float) -> Unit
) {
    BoxWithConstraints(modifier = modifier) {
        val density = androidx.compose.ui.platform.LocalDensity.current
        val widthPx = with(density) { maxWidth.toPx() }.coerceAtLeast(1f)
        val heightPx = with(density) { maxHeight.toPx() }.coerceAtLeast(1f)

        defaultControlSpecs.forEach { spec ->
            val position = positions[spec.id] ?: (spec.x to spec.y)
            if (!visible && !editMode) return@forEach
            val size = if (spec.small) (controlSize - 12).coerceAtLeast(42) else controlSize
            VirtualButton(
                label = spec.label,
                buttonId = spec.id,
                setButton = setButton,
                size = size,
                opacity = opacity,
                editMode = editMode,
                modifier = Modifier.offset {
                    IntOffset(
                        (position.first * widthPx - with(density) { size.dp.toPx() } / 2f).roundToInt(),
                        (position.second * heightPx - with(density) { size.dp.toPx() } / 2f).roundToInt()
                    )
                },
                onDrag = { dx, dy ->
                    if (editMode) {
                        // Envia deltas; o pai acumula sobre a posição mais recente.
                        onPositionChange(spec.id, dx / widthPx, dy / heightPx)
                    }
                }
            )
        }
    }
}

@Composable
private fun VideoSurface(
    setSurface: (Surface?) -> String,
    aspectRatio: Float,
    modifier: Modifier = Modifier
) {
    BoxWithConstraints(
        modifier = modifier,
        contentAlignment = Alignment.Center
    ) {
        val safeRatio = aspectRatio.coerceIn(0.75f, 2.4f)
        val availableRatio = maxWidth.value / maxHeight.value.coerceAtLeast(1f)
        val viewWidth: androidx.compose.ui.unit.Dp
        val viewHeight: androidx.compose.ui.unit.Dp
        if (availableRatio > safeRatio) {
            viewHeight = maxHeight
            viewWidth = maxHeight * safeRatio
        } else {
            viewWidth = maxWidth
            viewHeight = maxWidth / safeRatio
        }
        AndroidView(
        factory = { viewContext ->
            TextureView(viewContext).apply {
                // Permite que os controles Compose sejam desenhados por cima do vídeo.
                isOpaque = false
                surfaceTextureListener =
                    object : TextureView.SurfaceTextureListener {
                        override fun onSurfaceTextureAvailable(
                            surfaceTexture: SurfaceTexture,
                            width: Int,
                            height: Int
                        ) {
                            val outputSurface = Surface(surfaceTexture)
                            tag = outputSurface
                            setSurface(outputSurface)
                        }

                        override fun onSurfaceTextureSizeChanged(
                            surfaceTexture: SurfaceTexture,
                            width: Int,
                            height: Int
                        ) {
                            // A superfície permanece conectada durante o redimensionamento.
                        }

                        override fun onSurfaceTextureDestroyed(
                            surfaceTexture: SurfaceTexture
                        ): Boolean {
                            setSurface(null)
                            (tag as? Surface)?.release()
                            tag = null
                            return true
                        }

                        override fun onSurfaceTextureUpdated(
                            surfaceTexture: SurfaceTexture
                        ) {
                        }
                    }
            }
        },
        modifier = Modifier.width(viewWidth).height(viewHeight)
        )
    }
}

@Composable
private fun VideoDiagnostics(
    values: IntArray
) {
    val callbacks = values.getOrElse(0) { 0 }
    val presented = values.getOrElse(1) { 0 }
    val noSurface = values.getOrElse(2) { 0 }
    val lockFailures = values.getOrElse(3) { 0 }
    val postFailures = values.getOrElse(4) { 0 }
    val invalidFrames = values.getOrElse(5) { 0 }
    val pixelFormat = values.getOrElse(6) { 0 }
    val pitch = values.getOrElse(7) { 0 }
    val geometryResult = values.getOrElse(8) { 0 }
    val bufferWidth = values.getOrElse(9) { 0 }
    val bufferHeight = values.getOrElse(10) { 0 }
    val stride = values.getOrElse(11) { 0 }
    val renderedWidth = values.getOrElse(12) { 0 }
    val renderedHeight = values.getOrElse(13) { 0 }

    val formatName = when (pixelFormat) {
        0 -> "0RGB1555"
        1 -> "XRGB8888"
        2 -> "RGB565"
        else -> "Desconhecido ($pixelFormat)"
    }

    val summary = when {
        callbacks == 0 ->
            "O núcleo ainda não enviou quadros de vídeo."

        presented > 0 ->
            "O Android recebeu e apresentou quadros."

        noSurface > 0 ->
            "O núcleo enviou quadros, mas não havia superfície conectada."

        lockFailures > 0 ->
            "Falha ao bloquear o buffer de vídeo do Android."

        postFailures > 0 ->
            "Falha ao apresentar os quadros na tela."

        invalidFrames > 0 ->
            "O núcleo enviou quadros nulos ou inválidos."

        else ->
            "O núcleo enviou callbacks, mas nenhum quadro foi confirmado na tela."
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(Panel, RoundedCornerShape(18.dp))
            .padding(16.dp)
    ) {
        Text(
            "Diagnóstico de vídeo",
            color = White,
            fontSize = 20.sp
        )

        Spacer(Modifier.height(8.dp))

        Text(
            summary,
            color = if (presented > 0) Color(0xFF70E0A0) else Color(0xFFFFC46B),
            fontSize = 13.sp
        )

        Spacer(Modifier.height(14.dp))

        val rows = listOf(
            "Callbacks recebidos" to callbacks,
            "Quadros apresentados" to presented,
            "Callbacks sem superfície" to noSurface,
            "Falhas de bloqueio" to lockFailures,
            "Falhas de apresentação" to postFailures,
            "Quadros inválidos" to invalidFrames,
            "Formato de pixel" to formatName,
            "Pitch (bytes)" to pitch.toString(),
            "Resultado geometry" to geometryResult.toString(),
            "Buffer de vídeo" to "${bufferWidth} × ${bufferHeight}",
            "Stride (pixels)" to stride.toString(),
            "Área renderizada" to "${renderedWidth} × ${renderedHeight}"
        )

        rows.forEach { (label, value) ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    label,
                    color = Color.LightGray,
                    fontSize = 12.sp
                )
                Text(
                    value.toString(),
                    color = White,
                    fontSize = 12.sp
                )
            }
        }

        Spacer(Modifier.height(8.dp))

        Text(
            "Os contadores são fornecidos pelo motor nativo.",
            color = Color.Gray,
            fontSize = 11.sp
        )
    }
}

@Composable
private fun DisplaySettings(
    ratio: String,
    onRatioChange: (String) -> Unit,
    width: Int,
    height: Int,
    diagnostics: IntArray,
    engineVersion: String,
    coreStatus: String,
    controlSize: Int,
    onControlSizeChange: (Int) -> Unit,
    controlOpacity: Int,
    onControlOpacityChange: (Int) -> Unit,
    hideControlsWithController: Boolean,
    onHideControlsChange: (Boolean) -> Unit,
    controllerConnected: Boolean,
    compatibilityMode: Boolean,
    onCompatibilityModeChange: (Boolean) -> Unit,
    disableOverscanCrop: Boolean,
    onDisableOverscanCropChange: (Boolean) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    var technicalExpanded by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(Panel, RoundedCornerShape(18.dp))
            .padding(18.dp)
    ) {
        Text(
            "Configurações de vídeo e controles",
            color = White,
            fontSize = 21.sp
        )

        Spacer(Modifier.height(12.dp))

        Text(
            "Proporção da tela",
            color = White
        )

        Box {
            OutlinedButton(
                onClick = { expanded = true },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(ratio, color = White)
                Spacer(Modifier.weight(1f))
                Icon(
                    Icons.Default.ArrowDropDown,
                    contentDescription = "Selecionar"
                )
            }

            DropdownMenu(
                expanded = expanded,
                onDismissRequest = { expanded = false }
            ) {
                screenRatios.forEach { option ->
                    DropdownMenuItem(
                        text = { Text(option) },
                        onClick = {
                            onRatioChange(option)
                            expanded = false
                        }
                    )
                }
            }
        }

        Spacer(Modifier.height(12.dp))

        Text(
            "Original mantém a proporção do jogo. 4:3 é o formato clássico do PS1.",
            color = Color.LightGray,
            fontSize = 12.sp
        )

        Spacer(Modifier.height(18.dp))
        HorizontalDivider(color = Color.DarkGray)
        Spacer(Modifier.height(14.dp))
        Text("Controles virtuais", color = White, fontSize = 18.sp)
        Text("Tamanho: $controlSize dp", color = Color.LightGray, fontSize = 12.sp)
        Slider(value = controlSize.toFloat(), onValueChange = { onControlSizeChange(it.roundToInt().coerceIn(48, 84)) }, valueRange = 48f..84f)
        Text("Transparência: $controlOpacity%", color = Color.LightGray, fontSize = 12.sp)
        Slider(value = controlOpacity.toFloat(), onValueChange = { onControlOpacityChange(it.roundToInt().coerceIn(20, 100)) }, valueRange = 20f..100f)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Ocultar quando conectar controle", color = White, fontSize = 14.sp)
                Text(if (controllerConnected) "Controle físico detectado" else "Nenhum controle detectado", color = Color.LightGray, fontSize = 11.sp)
            }
            Switch(checked = hideControlsWithController, onCheckedChange = onHideControlsChange)
        }
        HorizontalDivider(color = Color.DarkGray)
        Spacer(Modifier.height(14.dp))
        Text("Compatibilidade e imagem", color = White, fontSize = 18.sp)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Modo de compatibilidade", color = White, fontSize = 14.sp)
                Text("Tenta usar o interpretador em vez do recompilador dinâmico. Aplicado ao abrir o próximo jogo.", color = Color.LightGray, fontSize = 11.sp)
            }
            Switch(checked = compatibilityMode, onCheckedChange = onCompatibilityModeChange)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Mostrar quadro completo", color = White, fontSize = 14.sp)
                Text("Desativa o corte de overscan do núcleo. Aplicado ao abrir o próximo jogo.", color = Color.LightGray, fontSize = 11.sp)
            }
            Switch(checked = disableOverscanCrop, onCheckedChange = onDisableOverscanCropChange)
        }
        Spacer(Modifier.height(18.dp))

        OutlinedButton(
            onClick = { technicalExpanded = !technicalExpanded },
            modifier = Modifier.fillMaxWidth()
        ) {
            Icon(Icons.Default.Info, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text(if (technicalExpanded) "Ocultar informações técnicas" else "Informações técnicas")
            Spacer(Modifier.weight(1f))
            Icon(
                if (technicalExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                contentDescription = null
            )
        }

        if (technicalExpanded) {
            Spacer(Modifier.height(12.dp))
            Text("Motor: $engineVersion", color = Color.LightGray, fontSize = 12.sp)
            Spacer(Modifier.height(6.dp))
            Text("Estado do núcleo:", color = White, fontSize = 13.sp)
            Text(coreStatus, color = Color.LightGray, fontSize = 11.sp)
            Spacer(Modifier.height(12.dp))
            Text(
                "Resolução informada pelo núcleo: ${width} × ${height}",
                color = Color.LightGray,
                fontSize = 12.sp
            )
            Spacer(Modifier.height(12.dp))
            VideoDiagnostics(diagnostics)
        }
    }
}

@Composable
private fun PlaceholderPage(
    title: String,
    description: String
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(Panel, RoundedCornerShape(16.dp))
            .padding(20.dp)
    ) {
        Text(title, color = White, fontSize = 21.sp)
        Spacer(Modifier.height(12.dp))
        Text(description, color = Color.LightGray)
    }
}

@Composable
private fun SPPL1App(
    activity: MainActivity,
    engineVersion: String,
    coreStatus: String,
    loadGame: (String) -> String,
    setSurface: (Surface?) -> String,
    setButton: (Int, Boolean) -> Unit,
    setPaused: (Boolean) -> Unit,
    setEmulationSpeed: (Float) -> Unit,
    stopGame: () -> String,
    getVideoGeometry: () -> IntArray,
    getVideoDiagnostics: () -> IntArray,
    saveState: (String) -> String,
    loadState: (String) -> String,
    setCheat: (Int, Boolean, String) -> Unit,
    resetCheats: () -> Unit,
    setCoreOption: (String, String) -> Boolean
) {
    val context = LocalContext.current

    val preferences = remember {
        context.getSharedPreferences(
            "sppl1_settings",
            Context.MODE_PRIVATE
        )
    }

    val gamesDirectory = remember {
        File(context.filesDir, "games").apply { mkdirs() }
    }

    var ratio by remember {
        mutableStateOf(
            preferences.getString("screen_ratio", "4:3") ?: "4:3"
        )
    }
    var enhancedResolution by remember {
        mutableStateOf(preferences.getBoolean("enhanced_resolution_2x", false))
    }
    var controlSize by remember { mutableIntStateOf(preferences.getInt("virtual_control_size", 64).coerceIn(48, 84)) }
    var controlOpacity by remember { mutableIntStateOf(preferences.getInt("virtual_control_opacity", 62).coerceIn(20, 100)) }
    var hideControlsWithController by remember { mutableStateOf(preferences.getBoolean("hide_controls_with_controller", true)) }
    var controllerConnected by remember { mutableStateOf(false) }
    var compatibilityMode by remember { mutableStateOf(preferences.getBoolean("compatibility_mode", false)) }
    var disableOverscanCrop by remember { mutableStateOf(preferences.getBoolean("disable_overscan_crop", true)) }
    val controlPositions = remember {
        mutableStateMapOf<Int, Pair<Float, Float>>().apply {
            defaultControlPositions().forEach { (id, point) ->
                put(
                    id,
                    preferences.getFloat("control_x_" + id, point.first) to
                        preferences.getFloat("control_y_" + id, point.second)
                )
            }
        }
    }

    var selectedTab by remember { mutableIntStateOf(0) }
    var games by remember { mutableStateOf(scanGames(gamesDirectory)) }
    var importStatus by remember { mutableStateOf("") }
    var importing by remember { mutableStateOf(false) }
    var loadingGame by remember { mutableStateOf(false) }
    var gameStatus by remember {
        mutableStateOf("Nenhum jogo carregado.")
    }

    var selectedGame by remember { mutableStateOf<GameEntry?>(null) }
    var gameplay by remember { mutableStateOf(false) }
    var paused by remember { mutableStateOf(false) }
    var editingControls by remember { mutableStateOf(false) }
    var emulationSpeed by remember { mutableIntStateOf(1) }
    var pauseMessage by remember { mutableStateOf("") }
    var cheatCode by remember { mutableStateOf("") }
    var cheatIdentity by remember { mutableStateOf("Identificação ainda não realizada.") }
    var cheatStatus by remember { mutableStateOf("Os cheats serão procurados ao carregar um jogo.") }
    var cheatLoading by remember { mutableStateOf(false) }
    var automaticCheats by remember { mutableStateOf<List<AutoCheat>>(emptyList()) }
    val activeAutomaticCheats = remember { mutableStateListOf<Int>() }

    var videoWidth by remember { mutableIntStateOf(0) }
    var videoHeight by remember { mutableIntStateOf(0) }
    var videoDiagnostics by remember {
        mutableStateOf(IntArray(14))
    }

    LaunchedEffect(Unit) {
        while (true) {
            try {
                val dimensions = getVideoGeometry()
                if (dimensions.size >= 2) {
                    videoWidth = dimensions[0]
                    videoHeight = dimensions[1]
                }

                val diagnostics = getVideoDiagnostics()
                if (diagnostics.size >= 14) {
                    videoDiagnostics = diagnostics
                }
                controllerConnected = InputDevice.getDeviceIds().any { deviceId ->
                    val device = InputDevice.getDevice(deviceId)
                    device != null && (
                        (device.sources and InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD ||
                        (device.sources and InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK
                    )
                }
            } catch (_: Exception) {
                // Nova tentativa no próximo ciclo.
            }

            delay(250)
        }
    }

    val folderPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            try {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            } catch (_: Exception) {
                // Alguns provedores não oferecem permissão persistente.
            }

            importing = true
            importStatus = "Copiando a pasta e seus arquivos..."

            Thread {
                try {
                    val destination = File(
                        gamesDirectory,
                        "Biblioteca_${System.currentTimeMillis()}"
                    )

                    val count = copySelectedTree(
                        context,
                        uri,
                        destination
                    )

                    val found = scanGames(gamesDirectory)

                    activity.runOnUiThread {
                        games = found
                        importing = false
                        importStatus =
                            "$count arquivos copiados. ${found.size} jogos encontrados."
                    }
                } catch (error: Exception) {
                    activity.runOnUiThread {
                        importing = false
                        importStatus =
                            "Erro ao copiar pasta: ${error.message}"
                    }
                }
            }.start()
        }
    }

    fun exitGameplay() {
        setEmulationSpeed(1f)
        emulationSpeed = 1
        editingControls = false
        setPaused(false)
        stopGame()

        for (button in 0..15) {
            setButton(button, false)
        }

        setSurface(null)
        paused = false
        gameplay = false
        selectedGame = null

        activity.requestedOrientation =
            ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED

        activity.window.decorView.systemUiVisibility = 0
    }

    fun openGame(game: GameEntry) {
        if (loadingGame) return

        loadingGame = true
        gameStatus = "Carregando ${game.title}..."
        activity.requestedOrientation =
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE

        Thread {
            setCoreOption(
                "pcsx_rearmed_neon_enhancement_enable",
                if (enhancedResolution) "enabled" else "disabled"
            )
            // O modo de compatibilidade desativa o recompilador dinâmico do PCSX-ReARMed.
            val drcApplied = setCoreOption(
                "pcsx_rearmed_drc",
                if (compatibilityMode) "disabled" else "enabled"
            )
            val overscanApplied = setCoreOption(
                "pcsx_rearmed_crop_overscan",
                if (disableOverscanCrop) "disabled" else "enabled"
            )
            activity.runOnUiThread {
                val details = mutableListOf<String>()
                if (compatibilityMode && !drcApplied) details.add("DRC não aceito pelo núcleo")
                if (!overscanApplied) details.add("opção de overscan não disponível neste núcleo")
                if (details.isNotEmpty()) pauseMessage = details.joinToString(" • ")
            }
            val result = try {
                loadGame(game.file.absolutePath)
            } catch (error: Exception) {
                "Erro ao carregar: ${error.message}"
            }

            activity.runOnUiThread {
                loadingGame = false
                gameStatus = result
                if (result.startsWith("Jogo aceito pelo núcleo")) {
                    selectedGame = game
                    paused = false
                    gameplay = true
                    automaticCheats = emptyList()
                    activeAutomaticCheats.clear()
                    cheatIdentity = "Lendo identificação do disco..."
                    cheatStatus = "Buscando códigos específicos para o jogo..."
                    cheatLoading = true
                    Thread {
                        val found = searchAutomaticCheats(context, game.file, game.title)
                        activity.runOnUiThread {
                            cheatIdentity = found.identity
                            automaticCheats = found.cheats
                            cheatStatus = found.message
                            cheatLoading = false
                        }
                    }.start()
                } else {
                    activity.requestedOrientation =
                        ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                }
            }
        }.start()
    }
    BackHandler(enabled = gameplay) {
        if (editingControls) {
            editingControls = false
            setPaused(false)
            paused = false
        } else if (paused) {
            setPaused(false)
            paused = false
        } else {
            paused = true
            setPaused(true)
        }
    }

    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Purple,
            background = Background,
            surface = Panel
        )
    ) {
        if (gameplay) {
            LaunchedEffect(gameplay) {
                WindowCompat.setDecorFitsSystemWindows(activity.window, false)
                val controller = WindowInsetsControllerCompat(
                    activity.window,
                    activity.window.decorView
                )
                controller.systemBarsBehavior =
                    WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                controller.hide(WindowInsetsCompat.Type.systemBars())
            }

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black)
            ) {
                val selectedAspect = when (ratio) {
                    "4:3" -> 4f / 3f
                    "16:9" -> 16f / 9f
                    "16:10" -> 16f / 10f
                    "Esticar" -> 2.4f
                    else -> if (videoWidth > 0 && videoHeight > 0) videoWidth.toFloat() / videoHeight.toFloat() else 4f / 3f
                }
                VideoSurface(
                    setSurface = setSurface,
                    aspectRatio = selectedAspect,
                    modifier = Modifier.fillMaxSize().zIndex(-1f)
                )

                GameplayControls(
                    modifier = Modifier.fillMaxSize().zIndex(2f),
                    setButton = setButton,
                    positions = controlPositions,
                    controlSize = controlSize,
                    opacity = controlOpacity / 100f,
                    visible = !hideControlsWithController || !controllerConnected,
                    editMode = editingControls,
                    onPositionChange = { id, x, y ->
                        // Use the latest stored position, not the position captured when dragging began.
                        val current = controlPositions[id] ?: (0.5f to 0.5f)
                        val safeX = (current.first + x).coerceIn(0.03f, 0.97f)
                        val safeY = (current.second + y).coerceIn(0.06f, 0.94f)
                        controlPositions[id] = safeX to safeY
                        preferences.edit()
                            .putFloat("control_x_" + id, safeX)
                            .putFloat("control_y_" + id, safeY)
                            .apply()
                    }
                )

                Row(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(6.dp)
                        .background(Color(0x99090B16), RoundedCornerShape(28.dp))
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                        .zIndex(10f),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(
                        onClick = {
                            emulationSpeed = when (emulationSpeed) { 1 -> 2; 2 -> 3; 3 -> 4; else -> 1 }
                            setEmulationSpeed(emulationSpeed.toFloat())
                        }
                    ) {
                        Text(emulationSpeed.toString() + "x", color = if (emulationSpeed > 1) Color(0xFF80DFA8) else White)
                    }
                    if (editingControls) {
                        TextButton(onClick = {
                            editingControls = false
                            setPaused(false)
                            paused = false
                        }) { Text("Concluir", color = White) }
                    } else {
                    IconButton(
                        onClick = {
                            paused = !paused
                            setPaused(paused)
                        }
                    ) {
                        Icon(
                            if (paused) Icons.Default.PlayArrow
                            else Icons.Default.Pause,
                            contentDescription = "Pausar",
                            tint = White
                        )
                    }

                    IconButton(
                        onClick = {
                            paused = true
                            setPaused(true)
                        }
                    ) {
                        Icon(
                            Icons.Default.Menu,
                            contentDescription = "Menu",
                            tint = White
                        )
                    }
                    }
                }

                if (editingControls) {
                    Row(
                        modifier = Modifier.align(Alignment.BottomCenter).padding(12.dp)
                            .background(Color(0xCC171B2B), RoundedCornerShape(12.dp)).padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Arraste os botões para reposicionar", color = White, fontSize = 12.sp)
                        Spacer(Modifier.width(8.dp))
                        TextButton(onClick = {
                            defaultControlPositions().forEach { (id, point) ->
                                controlPositions[id] = point
                                preferences.edit().putFloat("control_x_" + id, point.first)
                                    .putFloat("control_y_" + id, point.second).apply()
                            }
                        }) { Text("Padrão", color = White) }
                    }
                }

                if (paused && !editingControls) {
                    Box(
                        modifier = Modifier.fillMaxSize().background(Color(0xD9090B16)).zIndex(3f),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth(0.92f).fillMaxHeight(0.9f)
                                .widthIn(max = 520.dp)
                                .background(Panel, RoundedCornerShape(20.dp))
                                .padding(18.dp).verticalScroll(rememberScrollState()),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text("Jogo pausado", color = White, fontSize = 24.sp)
                            Text(selectedGame?.title ?: "SPPL1", color = Color.LightGray)
                            if (pauseMessage.isNotBlank()) {
                                Spacer(Modifier.height(8.dp))
                                Text(pauseMessage, color = Color(0xFF80DFA8), fontSize = 12.sp)
                            }
                            Spacer(Modifier.height(12.dp))
                            Button(onClick = {
                                setPaused(false); paused = false; pauseMessage = ""
                            }, modifier = Modifier.fillMaxWidth()) {
                                Icon(Icons.Default.PlayArrow, contentDescription = null)
                                Spacer(Modifier.width(8.dp)); Text("Continuar")
                            }
                            Button(onClick = {
                                val file = File(context.filesDir, "states/${safeFileName(selectedGame?.title ?: "jogo")}.state")
                                pauseMessage = "Salvando estado..."
                                Thread {
                                    val result = saveState(file.absolutePath)
                                    activity.runOnUiThread { pauseMessage = result }
                                }.start()
                            }, modifier = Modifier.fillMaxWidth()) {
                                Icon(Icons.Default.Save, contentDescription = null)
                                Spacer(Modifier.width(8.dp)); Text("Salvar estado")
                            }
                            OutlinedButton(onClick = {
                                val file = File(context.filesDir, "states/${safeFileName(selectedGame?.title ?: "jogo")}.state")
                                pauseMessage = "Carregando estado..."
                                Thread {
                                    val result = loadState(file.absolutePath)
                                    activity.runOnUiThread { pauseMessage = result }
                                }.start()
                            }, modifier = Modifier.fillMaxWidth()) {
                                Icon(Icons.Default.FolderOpen, contentDescription = null)
                                Spacer(Modifier.width(8.dp)); Text("Carregar estado")
                            }
                            OutlinedButton(onClick = {
                                pauseMessage = "Gravando cartão de memória..."
                                Thread {
                                    val result = try { activity.nativeFlushSaveRam() }
                                    catch (error: Exception) { "Falha ao salvar cartão: ${error.message}" }
                                    activity.runOnUiThread { pauseMessage = result }
                                }.start()
                            }, modifier = Modifier.fillMaxWidth()) {
                                Icon(Icons.Default.Save, contentDescription = null)
                                Spacer(Modifier.width(8.dp)); Text("Salvar cartão de memória")
                            }
                            HorizontalDivider(color = Color.DarkGray)
                            Text("Controles virtuais", color = White, fontSize = 18.sp)
                            Text("Tamanho dos botões: " + controlSize + " dp", color = Color.LightGray, fontSize = 12.sp)
                            Slider(
                                value = controlSize.toFloat(),
                                onValueChange = { value ->
                                    controlSize = value.roundToInt()
                                    preferences.edit().putInt("virtual_control_size", controlSize).apply()
                                },
                                valueRange = 48f..84f
                            )
                            Text("Transparência: " + controlOpacity + "%", color = Color.LightGray, fontSize = 12.sp)
                            Slider(
                                value = controlOpacity.toFloat(),
                                onValueChange = { value ->
                                    controlOpacity = value.roundToInt().coerceIn(20, 100)
                                    preferences.edit().putInt("virtual_control_opacity", controlOpacity).apply()
                                },
                                valueRange = 20f..100f
                            )
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("Ocultar com controle físico", color = White, fontSize = 14.sp)
                                    Text(if (controllerConnected) "Controle detectado" else "Sem controle detectado", color = Color.LightGray, fontSize = 11.sp)
                                }
                                Switch(
                                    checked = hideControlsWithController,
                                    onCheckedChange = { enabled ->
                                        hideControlsWithController = enabled
                                        preferences.edit().putBoolean("hide_controls_with_controller", enabled).apply()
                                    }
                                )
                            }
                            Button(onClick = { editingControls = true }, modifier = Modifier.fillMaxWidth()) {
                                Icon(Icons.Default.OpenWith, contentDescription = null)
                                Spacer(Modifier.width(8.dp))
                                Text("Editar posição dos botões")
                            }
                            OutlinedButton(onClick = {
                                defaultControlPositions().forEach { (id, point) ->
                                    controlPositions[id] = point
                                    preferences.edit().putFloat("control_x_" + id, point.first)
                                        .putFloat("control_y_" + id, point.second).apply()
                                }
                                pauseMessage = "Layout padrão restaurado."
                            }, modifier = Modifier.fillMaxWidth()) { Text("Restaurar layout padrão") }
                            HorizontalDivider(color = Color.DarkGray)
                            Text("Compatibilidade de jogos modificados", color = White, fontSize = 18.sp)
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("Modo de compatibilidade", color = White, fontSize = 14.sp)
                                    Text("Desativa o recompilador dinâmico. Pode ajudar em alguns mods, mas reduzir o desempenho.", color = Color.LightGray, fontSize = 11.sp)
                                }
                                Switch(
                                    checked = compatibilityMode,
                                    onCheckedChange = { enabled ->
                                        compatibilityMode = enabled
                                        preferences.edit().putBoolean("compatibility_mode", enabled).apply()
                                        pauseMessage = "A compatibilidade será aplicada ao abrir o próximo jogo."
                                    }
                                )
                            }
                            HorizontalDivider(color = Color.DarkGray)
                            Text("Cheats automáticos", color = White, fontSize = 18.sp)
                            Text(cheatIdentity, color = Color.LightGray, fontSize = 12.sp)
                            if (cheatLoading) {
                                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                            }
                            Text(cheatStatus, color = if (automaticCheats.isEmpty()) Color.LightGray else Color(0xFF80DFA8), fontSize = 12.sp)
                            if (automaticCheats.isNotEmpty()) {
                                automaticCheats.forEach { cheat ->
                                    Row(
                                        modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(cheat.description, color = White, fontSize = 13.sp)
                                            Text(cheat.source, color = Color.LightGray, fontSize = 10.sp, maxLines = 1)
                                        }
                                        Switch(
                                            checked = activeAutomaticCheats.contains(cheat.index),
                                            onCheckedChange = { enabled ->
                                                setCheat(cheat.index, enabled, cheat.code)
                                                if (enabled) {
                                                    if (!activeAutomaticCheats.contains(cheat.index)) activeAutomaticCheats.add(cheat.index)
                                                } else {
                                                    activeAutomaticCheats.remove(cheat.index)
                                                }
                                            }
                                        )
                                    }
                                }
                            }
                            OutlinedButton(onClick = {
                                resetCheats()
                                activeAutomaticCheats.clear()
                                pauseMessage = "Todos os cheats foram desativados."
                            }, modifier = Modifier.fillMaxWidth()) { Text("Desativar todos os cheats") }
                            Text("Fonte: Libretro Database • CC BY-SA 4.0. Os códigos podem variar entre revisões; confirme a região identificada antes de ativar.", color = Color.LightGray, fontSize = 10.sp)
                            HorizontalDivider(color = Color.DarkGray)
                            Text("Cheat manual (avançado)", color = White, fontSize = 14.sp)
                            OutlinedTextField(
                                value = cheatCode,
                                onValueChange = { cheatCode = it },
                                modifier = Modifier.fillMaxWidth(),
                                label = { Text("Código compatível com PCSX-ReARMed") }
                            )
                            Button(onClick = {
                                if (cheatCode.isNotBlank()) {
                                    val index = automaticCheats.size
                                    setCheat(index, true, cheatCode.trim())
                                    pauseMessage = "Código manual enviado ao núcleo."
                                } else pauseMessage = "Digite um código primeiro."
                            }, modifier = Modifier.fillMaxWidth()) { Text("Aplicar código manual") }
                            HorizontalDivider(color = Color.DarkGray)
                            Text("Gráficos e tela", color = White, fontSize = 18.sp)
                            Text("Proporção atual: $ratio", color = Color.LightGray)
                            Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                listOf("Original", "4:3", "16:9", "Esticar").forEach { option ->
                                    FilterChip(
                                        selected = ratio == option,
                                        onClick = {
                                            ratio = option
                                            preferences.edit().putString("screen_ratio", option).apply()
                                        },
                                        label = { Text(option) }
                                    )
                                }
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("Resolução aprimorada 2x", color = White)
                                    Text(
                                        "Aumenta a resolução interna 3D do PCSX-ReARMed; pode reduzir o desempenho.",
                                        color = Color.LightGray, fontSize = 11.sp
                                    )
                                }
                                Switch(
                                    checked = enhancedResolution,
                                    onCheckedChange = { enabled ->
                                        enhancedResolution = enabled
                                        preferences.edit().putBoolean("enhanced_resolution_2x", enabled).apply()
                                        val accepted = setCoreOption(
                                            "pcsx_rearmed_neon_enhancement_enable",
                                            if (enabled) "enabled" else "disabled"
                                        )
                                        pauseMessage = if (accepted)
                                            "Opção 2x enviada ao núcleo. Pode ser necessário reiniciar o jogo."
                                        else
                                            "A opção será aplicada ao abrir o próximo jogo."
                                    }
                                )
                            }
                            Text(
                                "O PCSX-ReARMed oferece aprimoramento interno 2x, não 4x. 4x como ampliação de saída não equivale a renderização interna 4x.",
                                color = Color.LightGray, fontSize = 11.sp
                            )
                            OutlinedButton(onClick = {
                                exitGameplay()
                            }, modifier = Modifier.fillMaxWidth()) {
                                Icon(Icons.Default.ExitToApp, contentDescription = null)
                                Spacer(Modifier.width(8.dp)); Text("Voltar à biblioteca")
                            }
                        }
                    }
                }
            }
        } else {
            Scaffold(
                containerColor = Background,
                bottomBar = {
                    NavigationBar(containerColor = Panel) {
                        val items = listOf(
                            "Jogos" to Icons.Default.SportsEsports,
                            "Online" to Icons.Default.Public,
                            "Tradução" to Icons.Default.Translate,
                            "Ajustes" to Icons.Default.Settings
                        )

                        items.forEachIndexed { index, item ->
                            NavigationBarItem(
                                selected = selectedTab == index,
                                onClick = { selectedTab = index },
                                icon = {
                                    Icon(
                                        item.second,
                                        contentDescription = item.first
                                    )
                                },
                                label = { Text(item.first) }
                            )
                        }
                    }
                }
            ) { padding ->
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(padding)
                        .verticalScroll(rememberScrollState())
                        .padding(20.dp)
                ) {
                    Text(
                        "SPPL1",
                        color = White,
                        fontSize = 30.sp
                    )

                    Text(
                        "PLAYSTATION EMULATOR",
                        color = Purple,
                        fontSize = 11.sp
                    )

                    Spacer(Modifier.height(24.dp))

                    when (selectedTab) {
                        0 -> {
                            Text(
                                "Minha biblioteca",
                                color = White,
                                fontSize = 22.sp
                            )

                            Spacer(Modifier.height(12.dp))

                            Button(
                                onClick = {
                                    folderPicker.launch(null)
                                },
                                enabled = !importing && !loadingGame,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(
                                    Icons.Default.FolderOpen,
                                    contentDescription = null
                                )
                                Spacer(Modifier.width(8.dp))
                                Text("Selecionar pasta de jogos")
                            }

                            if (importing) {
                                Spacer(Modifier.height(12.dp))
                                LinearProgressIndicator(
                                    modifier = Modifier.fillMaxWidth(),
                                    color = Purple
                                )
                            }

                            if (importStatus.isNotEmpty()) {
                                Spacer(Modifier.height(10.dp))
                                Text(
                                    importStatus,
                                    color = Color.LightGray,
                                    fontSize = 13.sp
                                )
                            }

                            Spacer(Modifier.height(20.dp))

                            Card(
                                colors = CardDefaults.cardColors(
                                    containerColor = Panel
                                ),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(Modifier.padding(14.dp)) {
                                    Text(
                                        "Estado do emulador",
                                        color = White,
                                        fontSize = 16.sp
                                    )
                                    Spacer(Modifier.height(6.dp))
                                    Text(
                                        if (loadingGame) {
                                            "Carregando jogo..."
                                        } else {
                                            gameStatus.lineSequence().firstOrNull().orEmpty()
                                        },
                                        color = Color.LightGray,
                                        fontSize = 13.sp
                                    )
                                }
                            }

                            Spacer(Modifier.height(20.dp))

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    "Jogos encontrados",
                                    color = White,
                                    fontSize = 19.sp
                                )
                                Spacer(Modifier.weight(1f))
                                Text(
                                    games.size.toString(),
                                    color = Purple
                                )
                            }

                            Spacer(Modifier.height(10.dp))

                            if (games.isEmpty()) {
                                Text(
                                    "Sua biblioteca está vazia. Selecione uma pasta para procurar seus jogos.",
                                    color = Color.LightGray
                                )
                            } else {
                                games.forEach { game ->
                                    Card(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(vertical = 5.dp)
                                            .clickable {
                                                openGame(game)
                                            },
                                        colors = CardDefaults.cardColors(
                                            containerColor = Panel
                                        )
                                    ) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(14.dp),
                                            verticalAlignment =
                                                Alignment.CenterVertically
                                        ) {
                                            Icon(
                                                Icons.Default.SportsEsports,
                                                contentDescription = null,
                                                tint = Purple
                                            )

                                            Spacer(Modifier.width(12.dp))

                                            Column(
                                                modifier = Modifier.weight(1f)
                                            ) {
                                                Text(
                                                    game.title,
                                                    color = White
                                                )
                                                Text(
                                                    "${game.file.extension.uppercase()} • " +
                                                        String.format(
                                                            Locale.getDefault(),
                                                            "%.1f MB",
                                                            game.file.length() / 1048576.0
                                                        ),
                                                    color = Color.LightGray,
                                                    fontSize = 12.sp
                                                )
                                            }

                                            IconButton(
                                                onClick = { openGame(game) },
                                                enabled = !loadingGame
                                            ) {
                                                Icon(
                                                    Icons.Default.PlayArrow,
                                                    contentDescription = "Abrir jogo",
                                                    tint = Purple
                                                )
                                            }
                                        }
                                    }
                                }
                            }

                            Spacer(Modifier.height(12.dp))

                            OutlinedButton(
                                onClick = {
                                    games = scanGames(gamesDirectory)
                                    importStatus = "Biblioteca atualizada."
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(
                                    Icons.Default.Refresh,
                                    contentDescription = null
                                )
                                Spacer(Modifier.width(8.dp))
                                Text("Atualizar biblioteca")
                            }
                        }

                        1 -> PlaceholderPage(
                            "Multiplayer Online",
                            "Futuramente: partidas online e conexão entre jogadores."
                        )

                        2 -> PlaceholderPage(
                            "Tradução em tempo real",
                            "Futuramente: reconhecimento e tradução de textos dos jogos."
                        )

                        3 -> DisplaySettings(
                            ratio = ratio,
                            onRatioChange = { newRatio ->
                                ratio = newRatio
                                preferences.edit()
                                    .putString("screen_ratio", newRatio)
                                    .apply()
                            },
                            width = videoWidth,
                            height = videoHeight,
                            diagnostics = videoDiagnostics,
                            engineVersion = engineVersion,
                            coreStatus = coreStatus,
                            controlSize = controlSize,
                            onControlSizeChange = { value -> controlSize = value; preferences.edit().putInt("virtual_control_size", value).apply() },
                            controlOpacity = controlOpacity,
                            onControlOpacityChange = { value -> controlOpacity = value; preferences.edit().putInt("virtual_control_opacity", value).apply() },
                            hideControlsWithController = hideControlsWithController,
                            onHideControlsChange = { value -> hideControlsWithController = value; preferences.edit().putBoolean("hide_controls_with_controller", value).apply() },
                            controllerConnected = controllerConnected,
                            compatibilityMode = compatibilityMode,
                            onCompatibilityModeChange = { value -> compatibilityMode = value; preferences.edit().putBoolean("compatibility_mode", value).apply() },
                            disableOverscanCrop = disableOverscanCrop,
                            onDisableOverscanCropChange = { value -> disableOverscanCrop = value; preferences.edit().putBoolean("disable_overscan_crop", value).apply() }
                        )
                    }

                    Spacer(Modifier.height(24.dp))
                }
            }
        }
    }
}

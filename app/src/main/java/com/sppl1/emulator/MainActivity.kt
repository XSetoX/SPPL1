
package com.sppl1.emulator

import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.provider.DocumentsContract
import android.view.MotionEvent
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.content.pm.ActivityInfo
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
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
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.delay
import java.io.File
import java.util.Locale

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

    // Estas duas funções serão implementadas no próximo arquivo C++.
    external fun nativeSetEmulationPaused(paused: Boolean)
    external fun nativeStopGame(): String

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
                stopGame = ::nativeStopGame,
                getVideoGeometry = ::nativeGetVideoGeometry
            )
        }
    }

    override fun onDestroy() {
        for (button in 0..15) {
            nativeSetButtonState(button, false)
        }
        nativeSetSurface(null)
        super.onDestroy()
    }
}

private data class GameEntry(
    val file: File,
    val title: String
)

private data class TreeItem(
    val id: String,
    val name: String,
    val mime: String
)

private fun safeFileName(name: String): String {
    return name.replace(Regex("[^a-zA-Z0-9._ -]"), "_")
        .ifBlank { "arquivo" }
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
    val supported = setOf(
        "cue", "iso", "chd", "pbp", "img", "bin",
        "mdf", "ccd", "m3u"
    )

    val allFiles = directory.walkTopDown()
        .filter { it.isFile }
        .toList()

    val cueBases = allFiles
        .filter { it.extension.lowercase(Locale.ROOT) == "cue" }
        .map {
            it.parentFile?.absolutePath.orEmpty() +
                "/" + it.nameWithoutExtension.lowercase(Locale.ROOT)
        }
        .toSet()

    return allFiles
        .filter { file ->
            val extension = file.extension.lowercase(Locale.ROOT)
            if (extension !in supported) {
                false
            } else if (extension == "bin") {
                val base = file.parentFile?.absolutePath.orEmpty() +
                    "/" + file.nameWithoutExtension.lowercase(Locale.ROOT)
                base !in cueBases
            } else {
                true
            }
        }
        .sortedBy { it.name.lowercase(Locale.ROOT) }
        .map {
            GameEntry(
                it,
                it.nameWithoutExtension.ifBlank { it.name }
            )
        }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun VirtualButton(
    label: String,
    buttonId: Int,
    setButton: (Int, Boolean) -> Unit,
    size: Int = 54
) {
    var pressed by remember { mutableStateOf(false) }

    Box(
        modifier = Modifier
            .size(size.dp)
            .background(
                if (pressed) Purple else ButtonColor,
                CircleShape
            )
            .pointerInteropFilter { event ->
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
            },
        contentAlignment = Alignment.Center
    ) {
        Text(label, color = White, fontSize = 16.sp)
    }
}

@Composable
private fun GameplayControls(
    setButton: (Int, Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                VirtualButton("L1", Pad.L, setButton, 42)
                VirtualButton("L2", Pad.L2, setButton, 42)
            }
            Spacer(Modifier.height(8.dp))
            VirtualButton("↑", Pad.UP, setButton, 48)
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                VirtualButton("←", Pad.LEFT, setButton, 48)
                VirtualButton("↓", Pad.DOWN, setButton, 48)
                VirtualButton("→", Pad.RIGHT, setButton, 48)
            }
        }

        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                VirtualButton("R2", Pad.R2, setButton, 42)
                VirtualButton("R1", Pad.R, setButton, 42)
            }
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                VirtualButton("△", Pad.X, setButton, 48)
                VirtualButton("○", Pad.B, setButton, 48)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                VirtualButton("□", Pad.Y, setButton, 48)
                VirtualButton("✕", Pad.A, setButton, 48)
            }
        }
    }
}

@Composable
private fun VideoSurface(
    setSurface: (Surface?) -> String,
    modifier: Modifier = Modifier
) {
    AndroidView(
        factory = { viewContext ->
            SurfaceView(viewContext).apply {
                setBackgroundColor(android.graphics.Color.BLACK)
                holder.addCallback(
                    object : SurfaceHolder.Callback {
                        override fun surfaceCreated(holder: SurfaceHolder) {
                            setSurface(holder.surface)
                        }

                        override fun surfaceChanged(
                            holder: SurfaceHolder,
                            format: Int,
                            width: Int,
                            height: Int
                        ) {
                            setSurface(holder.surface)
                        }

                        override fun surfaceDestroyed(holder: SurfaceHolder) {
                            setSurface(null)
                        }
                    }
                )
            }
        },
        modifier = modifier
    )
}

@Composable
private fun DisplaySettings(
    ratio: String,
    onRatioChange: (String) -> Unit,
    width: Int,
    height: Int
) {
    var expanded by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(Panel, RoundedCornerShape(18.dp))
            .padding(18.dp)
    ) {
        Text(
            "Configurações de vídeo",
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
            "Resolução informada pelo núcleo: ${width} × ${height}",
            color = Color.LightGray,
            fontSize = 13.sp
        )

        Text(
            "Original mantém a proporção do jogo. 4:3 é o formato clássico do PS1.",
            color = Color.LightGray,
            fontSize = 12.sp
        )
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
    stopGame: () -> String,
    getVideoGeometry: () -> IntArray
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

    var videoWidth by remember { mutableIntStateOf(0) }
    var videoHeight by remember { mutableIntStateOf(0) }

    LaunchedEffect(Unit) {
        while (true) {
            try {
                val dimensions = getVideoGeometry()
                if (dimensions.size >= 2) {
                    videoWidth = dimensions[0]
                    videoHeight = dimensions[1]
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

        Thread {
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
                    activity.requestedOrientation =
                        ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                }
            }
        }.start()
    }

    BackHandler(enabled = gameplay) {
        if (paused) {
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
                activity.window.decorView.systemUiVisibility =
                    (
                        android.view.View.SYSTEM_UI_FLAG_FULLSCREEN or
                            android.view.View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                            android.view.View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
                            android.view.View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                            android.view.View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or
                            android.view.View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                        )
            }

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black)
            ) {
                Column(
                    modifier = Modifier.fillMaxSize(),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                        contentAlignment = Alignment.Center
                    ) {
                        VideoSurface(
                            setSurface = setSurface,
                            modifier = Modifier.fillMaxSize()
                        )
                    }

                    GameplayControls(setButton)
                }

                Row(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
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

                if (paused) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color(0xCC090B16)),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(
                            modifier = Modifier
                                .widthIn(max = 300.dp)
                                .background(
                                    Panel,
                                    RoundedCornerShape(20.dp)
                                )
                                .padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text(
                                "Jogo pausado",
                                color = White,
                                fontSize = 24.sp
                            )

                            Spacer(Modifier.height(8.dp))

                            Text(
                                selectedGame?.title ?: "SPPL1",
                                color = Color.LightGray
                            )

                            Spacer(Modifier.height(20.dp))

                            Button(
                                onClick = {
                                    setPaused(false)
                                    paused = false
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(
                                    Icons.Default.PlayArrow,
                                    contentDescription = null
                                )
                                Spacer(Modifier.width(8.dp))
                                Text("Continuar")
                            }

                            OutlinedButton(
                                onClick = { exitGameplay() },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(
                                    Icons.Default.ExitToApp,
                                    contentDescription = null
                                )
                                Spacer(Modifier.width(8.dp))
                                Text("Voltar à biblioteca")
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

                    Text(
                        engineVersion,
                        color = Color.LightGray,
                        fontSize = 11.sp
                    )

                    Text(
                        coreStatus,
                        color = Color.LightGray,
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
                                            gameStatus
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
                            height = videoHeight
                        )
                    }

                    Spacer(Modifier.height(24.dp))
                }
            }
        }
    }
}

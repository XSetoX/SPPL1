
package com.sppl1.emulator

import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.view.MotionEvent
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInteropFilter
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.delay
import java.io.File

private val Background = Color(0xFF090B16)
private val Panel = Color(0xFF171B2B)
private val Purple = Color(0xFF7957FF)
private val White = Color(0xFFF4F4FF)
private val ButtonColor = Color(0xFF292F49)
private val ActiveColor = Color(0xFF7957FF)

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

private val screenRatios = listOf(
    "Original",
    "4:3",
    "16:9",
    "16:10",
    "Esticar"
)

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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val systemDirectory = File(filesDir, "system").apply {
            mkdirs()
        }

        val savesDirectory = File(filesDir, "saves").apply {
            mkdirs()
        }

        val gamesDirectory = File(filesDir, "games").apply {
            mkdirs()
        }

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
                engineVersion = engineVersion,
                coreStatus = coreStatus,
                loadGame = ::nativeLoadGame,
                setSurface = ::nativeSetSurface,
                setButton = ::nativeSetButtonState,
                getVideoGeometry = {
                    nativeGetVideoGeometry()
                }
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

@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun VirtualButton(
    label: String,
    buttonId: Int,
    setButton: (Int, Boolean) -> Unit,
    modifier: Modifier = Modifier,
    size: Int = 58
) {
    var pressed by remember { mutableStateOf(false) }

    Box(
        modifier = modifier
            .size(size.dp)
            .background(
                if (pressed) ActiveColor else ButtonColor,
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
        Text(
            label,
            color = White,
            fontSize = 17.sp
        )
    }
}

@Composable
fun VirtualControls(
    setButton: (Int, Boolean) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(
                Panel,
                RoundedCornerShape(18.dp)
            )
            .padding(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                VirtualButton("L1", Pad.L, setButton, size = 48)
                VirtualButton("L2", Pad.L2, setButton, size = 48)
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                VirtualButton("R2", Pad.R2, setButton, size = 48)
                VirtualButton("R1", Pad.R, setButton, size = 48)
            }
        }

        Spacer(Modifier.height(16.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                VirtualButton("↑", Pad.UP, setButton, size = 54)

                Row(
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    VirtualButton("←", Pad.LEFT, setButton, size = 54)
                    Spacer(Modifier.width(4.dp))
                    VirtualButton("↓", Pad.DOWN, setButton, size = 54)
                    Spacer(Modifier.width(4.dp))
                    VirtualButton("→", Pad.RIGHT, setButton, size = 54)
                }
            }

            Column(
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    VirtualButton("△", Pad.X, setButton, size = 52)
                    VirtualButton("○", Pad.B, setButton, size = 52)
                }

                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    VirtualButton("□", Pad.Y, setButton, size = 52)
                    VirtualButton("✕", Pad.A, setButton, size = 52)
                }
            }
        }

        Spacer(Modifier.height(12.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            VirtualButton("SELECT", Pad.SELECT, setButton, size = 54)

            Spacer(Modifier.width(28.dp))

            VirtualButton("START", Pad.START, setButton, size = 54)
        }
    }
}

@Composable
fun VideoScreen(
    setSurface: (Surface?) -> String,
    ratio: String,
    originalWidth: Int,
    originalHeight: Int
) {
    val originalAspect = if (
        originalWidth > 0 && originalHeight > 0
    ) {
        originalWidth.toFloat() / originalHeight.toFloat()
    } else {
        4f / 3f
    }

    val aspect = when (ratio) {
        "Original" -> originalAspect
        "16:9" -> 16f / 9f
        "16:10" -> 16f / 10f
        else -> 4f / 3f
    }

    BoxWithConstraints(
        modifier = Modifier.fillMaxWidth(),
        contentAlignment = Alignment.Center
    ) {
        val videoModifier = if (ratio == "Esticar") {
            Modifier
                .fillMaxWidth()
                .height(200.dp)
        } else {
            val availableHeight = minOf(maxHeight, 240.dp)
            val widthByHeight = availableHeight * aspect
            val videoWidth = minOf(maxWidth, widthByHeight)
            val videoHeight = videoWidth / aspect

            Modifier.size(
                width = videoWidth,
                height = videoHeight
            )
        }

        AndroidView(
            factory = { viewContext ->
                SurfaceView(viewContext).apply {
                    setBackgroundColor(
                        android.graphics.Color.BLACK
                    )

                    holder.addCallback(
                        object : SurfaceHolder.Callback {

                            override fun surfaceCreated(
                                holder: SurfaceHolder
                            ) {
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

                            override fun surfaceDestroyed(
                                holder: SurfaceHolder
                            ) {
                                setSurface(null)
                            }
                        }
                    )
                }
            },
            modifier = videoModifier
        )
    }
}

@Composable
fun DisplaySettings(
    ratio: String,
    onRatioChange: (String) -> Unit,
    originalWidth: Int,
    originalHeight: Int
) {
    var expanded by remember {
        mutableStateOf(false)
    }

    val resolutionDescription = if (
        originalWidth > 0 && originalHeight > 0
    ) {
        "$originalWidth × $originalHeight"
    } else {
        "Aguardando resolução do jogo"
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(
                Panel,
                RoundedCornerShape(18.dp)
            )
            .padding(18.dp)
    ) {
        Text(
            "Configurações de vídeo",
            color = White,
            fontSize = 21.sp
        )

        Spacer(Modifier.height(8.dp))

        Text(
            "Escolha a proporção da tela dos jogos.",
            color = Color.LightGray,
            fontSize = 13.sp
        )

        Spacer(Modifier.height(18.dp))

        Text(
            "Proporção da tela",
            color = White,
            fontSize = 15.sp
        )

        Spacer(Modifier.height(8.dp))

        Box {
            OutlinedButton(
                onClick = {
                    expanded = true
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    ratio,
                    color = White
                )

                Spacer(Modifier.weight(1f))

                Icon(
                    Icons.Default.ArrowDropDown,
                    contentDescription = "Selecionar proporção"
                )
            }

            DropdownMenu(
                expanded = expanded,
                onDismissRequest = {
                    expanded = false
                }
            ) {
                screenRatios.forEach { option ->
                    DropdownMenuItem(
                        text = {
                            Text(option)
                        },
                        onClick = {
                            onRatioChange(option)
                            expanded = false
                        },
                        trailingIcon = {
                            if (ratio == option) {
                                Icon(
                                    Icons.Default.Check,
                                    contentDescription = "Selecionado"
                                )
                            }
                        }
                    )
                }
            }
        }

        Spacer(Modifier.height(16.dp))

        Text(
            when (ratio) {
                "Original" ->
                    "Usa a proporção original do jogo. Resolução detectada: $resolutionDescription"

                "16:9" ->
                    "Formato widescreen."

                "16:10" ->
                    "Formato intermediário."

                "Esticar" ->
                    "A imagem ocupará toda a largura e poderá ficar distorcida."

                else ->
                    "Formato clássico de televisão e jogos de PS1."
            },
            color = Color.LightGray,
            fontSize = 13.sp
        )
    }
}

@Composable
fun SPPL1App(
    engineVersion: String,
    coreStatus: String,
    loadGame: (String) -> String,
    setSurface: (Surface?) -> String,
    setButton: (Int, Boolean) -> Unit,
    getVideoGeometry: () -> IntArray
) {
    val context = androidx.compose.ui.platform.LocalContext.current

    val preferences = remember {
        context.getSharedPreferences(
            "sppl1_settings",
            android.content.Context.MODE_PRIVATE
        )
    }

    var ratio by remember {
        mutableStateOf(
            preferences.getString("screen_ratio", "4:3") ?: "4:3"
        )
    }

    var videoWidth by remember {
        mutableIntStateOf(0)
    }

    var videoHeight by remember {
        mutableIntStateOf(0)
    }

    LaunchedEffect(Unit) {
        while (true) {
            try {
                val dimensions = getVideoGeometry()

                if (dimensions.size >= 2) {
                    videoWidth = dimensions[0]
                    videoHeight = dimensions[1]
                }
            } catch (_: Exception) {
                // A leitura será repetida no próximo ciclo.
            }

            delay(250)
        }
    }

    val mainHandler = remember {
        Handler(Looper.getMainLooper())
    }

    var selectedTab by remember {
        mutableIntStateOf(0)
    }

    var games by remember {
        mutableStateOf(listOf<File>())
    }

    var importStatus by remember {
        mutableStateOf("")
    }

    var gameStatus by remember {
        mutableStateOf("Nenhum jogo carregado.")
    }

    var importing by remember {
        mutableStateOf(false)
    }

    var loadingGame by remember {
        mutableStateOf(false)
    }

    val gamesDirectory = remember {
        File(context.filesDir, "games").apply {
            mkdirs()
        }
    }

    LaunchedEffect(Unit) {
        games = gamesDirectory.listFiles()
            ?.filter { it.isFile }
            ?.sortedBy { it.name.lowercase() }
            ?: emptyList()
    }

    val filePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->

        if (uri != null) {
            importing = true
            importStatus = "Importando jogo..."

            Thread {
                try {
                    val resolver = context.contentResolver
                    var fileName = "jogo_ps1"

                    resolver.query(
                        uri,
                        arrayOf(OpenableColumns.DISPLAY_NAME),
                        null,
                        null,
                        null
                    )?.use { cursor ->
                        if (cursor.moveToFirst()) {
                            val index = cursor.getColumnIndex(
                                OpenableColumns.DISPLAY_NAME
                            )

                            if (index >= 0) {
                                fileName = cursor.getString(index)
                                    ?: fileName
                            }
                        }
                    }

                    fileName = fileName.replace(
                        Regex("[^a-zA-Z0-9._-]"),
                        "_"
                    )

                    val destination = File(
                        gamesDirectory,
                        fileName
                    )

                    resolver.openInputStream(uri)?.use { input ->
                        destination.outputStream().use { output ->
                            input.copyTo(output)
                        }
                    } ?: throw Exception(
                        "Não foi possível abrir o arquivo."
                    )

                    mainHandler.post {
                        games = gamesDirectory.listFiles()
                            ?.filter { it.isFile }
                            ?.sortedBy { it.name.lowercase() }
                            ?: emptyList()

                        importStatus = "Jogo importado com sucesso!"
                        importing = false
                    }

                } catch (error: Exception) {
                    mainHandler.post {
                        importStatus =
                            "Erro ao importar: ${error.message}"
                        importing = false
                    }
                }
            }.start()
        }
    }

    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Purple,
            background = Background,
            surface = Panel
        )
    ) {
        Scaffold(
            containerColor = Background,
            bottomBar = {
                NavigationBar(containerColor = Panel) {
                    val navigationItems = listOf(
                        "Jogos" to Icons.Default.SportsEsports,
                        "Online" to Icons.Default.Public,
                        "Tradução" to Icons.Default.Translate,
                        "Ajustes" to Icons.Default.Settings
                    )

                    navigationItems.forEachIndexed { index, item ->
                        NavigationBarItem(
                            selected = selectedTab == index,
                            onClick = {
                                selectedTab = index
                            },
                            icon = {
                                Icon(
                                    item.second,
                                    contentDescription = item.first
                                )
                            },
                            label = {
                                Text(item.first)
                            }
                        )
                    }
                }
            }
        ) { padding ->

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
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

                Spacer(Modifier.height(20.dp))

                when (selectedTab) {

                    0 -> {
                        Text(
                            "Tela do emulador",
                            color = White,
                            fontSize = 18.sp
                        )

                        Spacer(Modifier.height(8.dp))

                        VideoScreen(
                            setSurface = setSurface,
                            ratio = ratio,
                            originalWidth = videoWidth,
                            originalHeight = videoHeight
                        )

                        Spacer(Modifier.height(12.dp))

                        VirtualControls(setButton)

                        Spacer(Modifier.height(18.dp))

                        Text(
                            "Minha biblioteca",
                            color = White,
                            fontSize = 22.sp
                        )

                        Spacer(Modifier.height(16.dp))

                        Button(
                            onClick = {
                                filePicker.launch(arrayOf("*/*"))
                            },
                            enabled = !importing && !loadingGame,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(
                                Icons.Default.Add,
                                contentDescription = null
                            )

                            Spacer(Modifier.width(8.dp))

                            Text("Adicionar jogo")
                        }

                        if (importStatus.isNotEmpty()) {
                            Spacer(Modifier.height(8.dp))

                            Text(
                                importStatus,
                                color = Color.LightGray
                            )
                        }

                        Spacer(Modifier.height(12.dp))

                        Card(
                            colors = CardDefaults.cardColors(
                                containerColor = Panel
                            ),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(14.dp)
                            ) {
                                Text(
                                    "Estado do jogo",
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

                        Spacer(Modifier.height(18.dp))

                        if (games.isEmpty()) {
                            Text(
                                "Sua biblioteca está vazia.",
                                color = Color.LightGray
                            )
                        } else {
                            LazyColumn {
                                items(
                                    games,
                                    key = { it.absolutePath }
                                ) { game ->
                                    Card(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(vertical = 5.dp),
                                        colors = CardDefaults.cardColors(
                                            containerColor = Panel
                                        )
                                    ) {
                                        Column(
                                            modifier = Modifier.padding(16.dp)
                                        ) {
                                            Text(
                                                game.name,
                                                color = White
                                            )

                                            Text(
                                                String.format(
                                                    "%.1f MB",
                                                    game.length() / 1048576.0
                                                ),
                                                color = Color.LightGray,
                                                fontSize = 12.sp
                                            )

                                            Spacer(Modifier.height(12.dp))

                                            Button(
                                                onClick = {
                                                    loadingGame = true
                                                    gameStatus =
                                                        "Preparando carregamento..."

                                                    Thread {
                                                        val result = try {
                                                            loadGame(
                                                                game.absolutePath
                                                            )
                                                        } catch (error: Exception) {
                                                            "Erro: ${error.message}"
                                                        }

                                                        mainHandler.post {
                                                            gameStatus = result
                                                            loadingGame = false
                                                        }
                                                    }.start()
                                                },
                                                enabled = !loadingGame && !importing,
                                                modifier = Modifier.fillMaxWidth()
                                            ) {
                                                Icon(
                                                    Icons.Default.PlayArrow,
                                                    contentDescription = null
                                                )

                                                Spacer(Modifier.width(8.dp))

                                                Text("Carregar jogo")
                                            }
                                        }
                                    }
                                }
                            }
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

                    3 -> {
                        DisplaySettings(
                            ratio = ratio,
                            onRatioChange = { newRatio ->
                                ratio = newRatio

                                preferences.edit()
                                    .putString("screen_ratio", newRatio)
                                    .apply()
                            },
                            originalWidth = videoWidth,
                            originalHeight = videoHeight
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun PlaceholderPage(
    title: String,
    description: String
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(
                Panel,
                RoundedCornerShape(16.dp)
            )
            .padding(20.dp)
    ) {
        Text(
            title,
            color = White,
            fontSize = 21.sp
        )

        Spacer(Modifier.height(12.dp))

        Text(
            description,
            color = Color.LightGray
        )
    }
}

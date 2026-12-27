
package com.sppl1.emulator

import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import java.io.File

private val Background = Color(0xFF090B16)
private val Panel = Color(0xFF171B2B)
private val Purple = Color(0xFF7957FF)
private val White = Color(0xFFF4F4FF)

class MainActivity : ComponentActivity() {

    companion object {
        init {
            System.loadLibrary("sppl1")
        }
    }

    external fun nativeGetVersion(): String

    external fun nativeSetDirectories(
        system: String,
        saves: String,
        games: String
    ): String

    external fun nativeSetSurface(surface: Surface?): String

    external fun nativeLoadCore(path: String): String

    external fun nativeLoadGame(path: String): String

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
                setSurface = ::nativeSetSurface
            )
        }
    }

    override fun onDestroy() {
        nativeSetSurface(null)
        super.onDestroy()
    }
}

@Composable
fun SPPL1App(
    engineVersion: String,
    coreStatus: String,
    loadGame: (String) -> String,
    setSurface: (Surface?) -> String
) {
    val context = androidx.compose.ui.platform.LocalContext.current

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

                Spacer(
                    modifier = Modifier.height(20.dp)
                )

                when (selectedTab) {

                    0 -> {
                        Text(
                            "Tela do emulador",
                            color = White,
                            fontSize = 18.sp
                        )

                        Spacer(
                            modifier = Modifier.height(8.dp)
                        )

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
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(200.dp)
                        )

                        Spacer(
                            modifier = Modifier.height(18.dp)
                        )

                        Text(
                            "Minha biblioteca",
                            color = White,
                            fontSize = 22.sp
                        )

                        Spacer(
                            modifier = Modifier.height(16.dp)
                        )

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

                            Spacer(
                                modifier = Modifier.width(8.dp)
                            )

                            Text("Adicionar jogo")
                        }

                        if (importStatus.isNotEmpty()) {
                            Spacer(
                                modifier = Modifier.height(8.dp)
                            )

                            Text(
                                importStatus,
                                color = Color.LightGray
                            )
                        }

                        Spacer(
                            modifier = Modifier.height(12.dp)
                        )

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

                                Spacer(
                                    modifier = Modifier.height(6.dp)
                                )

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

                        Spacer(
                            modifier = Modifier.height(18.dp)
                        )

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

                                            Spacer(
                                                modifier = Modifier.height(12.dp)
                                            )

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

                                                Spacer(
                                                    modifier = Modifier.width(8.dp)
                                                )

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

                    3 -> PlaceholderPage(
                        "Configurações",
                        "Futuramente: gráficos, desempenho, controles e compatibilidade."
                    )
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

        Spacer(
            modifier = Modifier.height(12.dp)
        )

        Text(
            description,
            color = Color.LightGray
        )
    }
}


package com.sppl1.emulator

import android.os.Bundle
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
    external fun nativeLoadCore(path: String): String

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val engineVersion = nativeGetVersion()
        val coreStatus = nativeLoadCore(
            applicationInfo.nativeLibraryDir + "/libretro.so"
        )

        setContent {
            SPPL1App(engineVersion, coreStatus)
        }
    }
}

@Composable
fun SPPL1App(engineVersion: String, coreStatus: String) {
    var selectedTab by remember { mutableIntStateOf(0) }
    var games by remember { mutableStateOf(listOf<String>()) }

    val filePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        uri?.let {
            games = games + (it.lastPathSegment ?: "Jogo selecionado")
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
                            onClick = { selectedTab = index },
                            icon = {
                                Icon(item.second, contentDescription = item.first)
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
                    .padding(20.dp)
            ) {
                Text("SPPL1", color = White, fontSize = 30.sp)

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

                Spacer(modifier = Modifier.height(28.dp))

                when (selectedTab) {
                    0 -> {
                        Text("Minha biblioteca", color = White, fontSize = 22.sp)

                        Spacer(modifier = Modifier.height(16.dp))

                        Button(
                            onClick = {
                                filePicker.launch(arrayOf("*/*"))
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Default.Add, contentDescription = null)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Adicionar jogo")
                        }

                        Spacer(modifier = Modifier.height(20.dp))

                        if (games.isEmpty()) {
                            Text(
                                "Sua biblioteca está vazia.",
                                color = Color.LightGray
                            )
                            Text(
                                "Adicione um jogo de PlayStation para começar.",
                                color = Color.Gray
                            )
                        } else {
                            LazyColumn {
                                items(games) { game ->
                                    Card(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(vertical = 5.dp),
                                        colors = CardDefaults.cardColors(
                                            containerColor = Panel
                                        )
                                    ) {
                                        Text(
                                            game,
                                            color = White,
                                            modifier = Modifier.padding(16.dp)
                                        )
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
fun PlaceholderPage(title: String, description: String) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(Panel, RoundedCornerShape(16.dp))
            .padding(20.dp)
    ) {
        Text(title, color = White, fontSize = 21.sp)
        Spacer(modifier = Modifier.height(12.dp))
        Text(description, color = Color.LightGray)
    }
}

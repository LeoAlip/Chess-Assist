package com.chessassist

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(
                primary = Color(0xFF8BC49A),
                background = Color(0xFF171D20),
                surface = Color(0xFF20282C)
            )) {
                Surface(Modifier.fillMaxSize()) { ChessAssistApp() }
            }
        }
    }
}

@Composable
private fun ChessAssistApp() {
    var page by remember { mutableStateOf("Home") }
    var fen by remember { mutableStateOf("rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 1") }
    BackHandler(page != "Home") { page = "Home" }
    Column(
        Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()
            .verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text("Chess Assist", style = MaterialTheme.typography.headlineLarge)
        Text("Version 0.6 • Practice and game review")
        when (page) {
            "Home" -> {
                Button(onClick = { page = "Practice" }, Modifier.fillMaxWidth()) { Text("Practice") }
                OutlinedButton(onClick = { page = "Review" }, Modifier.fillMaxWidth()) { Text("Review a position") }
                OutlinedButton(onClick = { page = "Settings" }, Modifier.fillMaxWidth()) { Text("Settings") }
                OutlinedButton(onClick = { page = "About" }, Modifier.fillMaxWidth()) { Text("About Chess Assist") }
            }
            "Practice" -> {
                Text("Practice", style = MaterialTheme.typography.titleLarge)
                Text("Use this space to work through chess positions and improve your understanding.")
                Text("Tip: review candidate moves, checks, captures and threats before choosing a move.")
                OutlinedButton(onClick = { page = "Home" }) { Text("Back") }
            }
            "Review" -> {
                Text("Position review", style = MaterialTheme.typography.titleLarge)
                Text("Paste a FEN position from a completed game to save it here for review.")
                OutlinedTextField(value = fen, onValueChange = { fen = it }, modifier = Modifier.fillMaxWidth(), label = { Text("FEN position") }, minLines = 3)
                Button(onClick = { page = "Saved review" }, enabled = fen.isNotBlank()) { Text("Continue") }
            }
            "Saved review" -> {
                Text("Position saved for review", style = MaterialTheme.typography.titleLarge)
                Text(fen)
                Text("This build provides position entry. Engine analysis and automatic board recognition are not included yet.")
                OutlinedButton(onClick = { page = "Review" }) { Text("Edit position") }
            }
            "Settings" -> {
                Text("Settings", style = MaterialTheme.typography.titleLarge)
                Text("Analysis settings will be available when the chess engine module is integrated.")
            }
            else -> {
                Text("Chess Assist 0.6", style = MaterialTheme.typography.titleLarge)
                Text("A chess practice and completed-game review companion.")
                Text("This app does not provide move recommendations during live online matches.")
                Text("Developer: Alip")
            }
        }
    }
}

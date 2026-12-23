package com.chessassist

import android.content.Context
import android.content.Intent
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(darkColorScheme(primary = Color(0xFF7FB08A), background = Color(0xFF171D20))) {
                Surface(Modifier.fillMaxSize()) { App() }
            }
        }
    }

    @Composable
    private fun App() {
        var page by remember { mutableStateOf("menu") }
        var reviewFen by remember { mutableStateOf<String?>(null) }
        BackHandler(page != "menu") { page = "menu" }
        val scroll = rememberScrollState()
        Column(Modifier.safeDrawingPadding().verticalScroll(scroll).padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(if (page == "menu") "Chess Assist" else page, style = MaterialTheme.typography.headlineMedium)
            when (page) {
                "menu" -> {
                    val context = LocalContext.current
                    val state = remember { context.getSharedPreferences(LiveCaptureService.STATE_PREFS, Context.MODE_PRIVATE) }
                    var running by remember { mutableStateOf(state.getBoolean("running", false)) }
                    Button({
                        if (running) {
                            context.startService(Intent(context, LiveCaptureService::class.java).setAction(LiveCaptureService.ACTION_STOP))
                            state.edit().putBoolean("running", false).apply()
                            running = false
                        } else page = "Start"
                    }, Modifier.fillMaxWidth()) { Text(if (running) "Stop" else "Start") }
                    OutlinedButton({ page = "Settings" }, Modifier.fillMaxWidth()) { Text("Settings") }
                    OutlinedButton({ page = "About" }, Modifier.fillMaxWidth()) { Text("About Chess Assist") }
                }
                "Start" -> {
                    Button({ page = "Practice and review" }, Modifier.fillMaxWidth()) { Text("Practice and review") }
                    OutlinedButton({ page = "Position analysis" }, Modifier.fillMaxWidth()) { Text("Position analysis") }
                    OutlinedButton({ page = "Live board recognition" }, Modifier.fillMaxWidth()) { Text("Live board recognition") }
                }
                "Practice and review" -> Practice()
                "Position analysis" -> EngineTest(initialFen = reviewFen)
                "Live board recognition" -> LiveRecognition(
                    onReview = { reviewFen = it; page = "Position analysis" },
                    onCalibrate = { page = "Position analysis" }
                )
                "Settings" -> {
                    EnginePreferences()
                }
                else -> Text("Version 0.6\nLive board recognition, personal practice, screenshot position analysis and reviewing completed games.\nDeveloper: Alip\nBuilt with Kotlin, Jetpack Compose and AndroidX (Apache 2.0).\nEngine: Stockfish 19 (GPL 3.0), source at github.com/official-stockfish/Stockfish.")
            }
        }
    }

    @Composable
    private fun EnginePreferences() {
        val scope = rememberCoroutineScope()
        val prefs by store.data.collectAsState(null)
        var depth by remember(prefs) { mutableFloatStateOf((prefs?.get(ENGINE_DEPTH) ?: 14).toFloat()) }
        var multiPv by remember(prefs) { mutableFloatStateOf((prefs?.get(MULTI_PV) ?: 3).toFloat()) }
        var elo by remember(prefs) { mutableFloatStateOf((prefs?.get(DEFAULT_ELO) ?: 1600).toFloat()) }
        Text("Engine settings", style = MaterialTheme.typography.titleLarge)
        Text("Default analysis depth: ${depth.toInt()}")
        Slider(depth, { depth = it }, valueRange = 6f..24f,
            onValueChangeFinished = { scope.launch { store.edit { it[ENGINE_DEPTH] = depth.toInt() } } })
        Text("Principal variations: ${multiPv.toInt()}")
        Slider(multiPv, { multiPv = it }, valueRange = 1f..5f, steps = 3,
            onValueChangeFinished = { scope.launch { store.edit { it[MULTI_PV] = multiPv.toInt() } } })
        Text("Default opponent ELO: ${elo.toInt()}")
        Slider(elo, { elo = it }, valueRange = 1320f..2800f,
            onValueChangeFinished = { scope.launch { store.edit { it[DEFAULT_ELO] = elo.toInt() } } })
        Text("Settings are saved automatically and used as defaults in analysis and practice.")
    }
}

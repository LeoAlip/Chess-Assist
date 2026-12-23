package com.chessassist

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.github.bhlangonijr.chesslib.Board
import com.github.bhlangonijr.chesslib.Piece
import com.github.bhlangonijr.chesslib.Square
import com.github.bhlangonijr.chesslib.move.Move

private const val START_FEN = "rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 1"
private val boardLight = Color(0xFFE7D7B8)
private val boardDark = Color(0xFF77966D)
private val accent = Color(0xFF8BC49A)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(
                primary = accent, secondary = Color(0xFFB6D5C0),
                background = Color(0xFF12191D), surface = Color(0xFF202A30)
            )) {
                Surface(Modifier.fillMaxSize()) { ChessAssistApp() }
            }
        }
    }
}

@Composable
private fun ChessAssistApp() {
    var page by remember { mutableStateOf("Home") }
    var fenInput by remember { mutableStateOf(START_FEN) }
    var pgnInput by remember { mutableStateOf("") }
    var message by remember { mutableStateOf("") }
    var depth by remember { mutableIntStateOf(14) }
    var multiPv by remember { mutableIntStateOf(3) }
    var sound by remember { mutableStateOf(true) }
    var arrows by remember { mutableStateOf(true) }
    var boardFen by remember { mutableStateOf(START_FEN) }
    var history by remember { mutableStateOf(listOf(START_FEN)) }
    var sanHistory by remember { mutableStateOf(listOf<String>()) }
    var ply by remember { mutableIntStateOf(0) }
    var selected by remember { mutableStateOf<String?>(null) }
    var refresh by remember { mutableIntStateOf(0) }
    var moveReviews by remember { mutableStateOf(emptyList<MoveReview>()) }
    var analysisMessage by remember { mutableStateOf("") }
    var isAnalysing by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    BackHandler(page != "Home") { page = "Home"; message = "" }

    val board = remember(boardFen, refresh) {
        Board().apply { loadFromFen(boardFen) }
    }
    val legalMoves = remember(boardFen, refresh) { board.legalMoves() }

    Column(
        Modifier.fillMaxSize().background(Color(0xFF12191D))
            .statusBarsPadding().navigationBarsPadding()
            .verticalScroll(rememberScrollState()).padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Column {
                Text("CHESS ASSIST", color = accent, fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp)
                Text(page, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
            }
            if (page != "Home") TextButton(onClick = { page = "Home"; message = "" }) { Text("HOME") }
        }

        when (page) {
            "Home" -> {
                Text("Your chess workspace", color = Color.LightGray)
                MenuCard("Practice board", "Play through legal moves on a chessboard.", "OPEN") { page = "Board"; boardFen = START_FEN; history = listOf(START_FEN); sanHistory = emptyList(); ply = 0 }
                MenuCard("Review a position", "Load a FEN position and inspect the board.", "REVIEW") { page = "FEN Import" }
                MenuCard("Review a game", "Paste a PGN game and step through its moves.", "IMPORT PGN") { page = "PGN Import" }
                MenuCard("Settings", "Configure review and analysis preferences.", "SETTINGS") { page = "Settings" }
                MenuCard("About", "App information and feature availability.", "ABOUT") { page = "About" }
                Text("Practice and completed-game review only. No live-game move assistance.", color = Color(0xFF9EAAA9), style = MaterialTheme.typography.bodySmall)
            }
            "Board" -> {
                Text(if (board.sideToMove.toString() == "WHITE") "White to move" else "Black to move", color = Color.LightGray)
                ChessBoardView(board, selected, legalMoves, onSquare = { square ->
                    val from = selected
                    if (from == null) {
                        val piece = board.getPiece(Square.valueOf(square))
                        if (piece != Piece.NONE && piece.pieceSide == board.sideToMove) selected = square
                    } else {
                        val chosen = legalMoves.firstOrNull { it.from.toString() == from && it.to.toString() == square }
                        if (chosen != null) {
                            val move = chosen
                            val notation = move.from.toString().lowercase() + move.to.toString().lowercase() +
                                if (move.promotion != Piece.NONE) move.promotion.toString().last().lowercase() else ""
                            board.doMove(move)
                            boardFen = board.fen
                            history = history.take(ply + 1) + boardFen
                            sanHistory = sanHistory.take(ply) + notation
                            ply += 1
                            selected = null
                            refresh++
                        } else {
                            val piece = board.getPiece(Square.valueOf(square))
                            selected = if (piece != Piece.NONE && piece.pieceSide == board.sideToMove) square else null
                        }
                    }
                })
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    OutlinedButton(onClick = { if (ply > 0) { ply--; boardFen = history[ply]; selected = null; refresh++ } }, enabled = ply > 0) { Text("Previous") }
                    Text("Position $ply / ${history.size - 1}", color = Color.LightGray, modifier = Modifier.align(Alignment.CenterVertically))
                    OutlinedButton(onClick = { if (ply < history.lastIndex) { ply++; boardFen = history[ply]; selected = null; refresh++ } }, enabled = ply < history.lastIndex) { Text("Next") }
                }
                Text("Move list", style = MaterialTheme.typography.titleMedium)
                Text(if (sanHistory.isEmpty()) "No moves yet. Select a piece, then a highlighted legal destination." else sanHistory.chunked(2).mapIndexed { i, pair -> "${i + 1}. ${pair.joinToString(" ")}" }.joinToString("   "), color = Color.LightGray)
                OutlinedButton(onClick = { boardFen = START_FEN; history = listOf(START_FEN); sanHistory = emptyList(); ply = 0; selected = null; refresh++ }) { Text("Reset board") }
                Text("Move input is local practice only. This board does not connect to an online game.", color = Color(0xFF9EAAA9), style = MaterialTheme.typography.bodySmall)
            }
            "FEN Import" -> {
                Text("Paste a FEN string from a position you want to study.")
                OutlinedTextField(fenInput, { fenInput = it }, Modifier.fillMaxWidth(), label = { Text("FEN") }, minLines = 3, keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None))
                Button(onClick = {
                    try {
                        val parsed = Board().apply { loadFromFen(fenInput.trim()) }
                        boardFen = parsed.fen; history = listOf(parsed.fen); sanHistory = emptyList(); ply = 0; refresh++; page = "Board"; message = ""
                    } catch (e: Exception) { message = "That FEN could not be loaded. Check all six FEN fields." }
                }, modifier = Modifier.fillMaxWidth()) { Text("Load position") }
                if (message.isNotBlank()) Text(message, color = Color(0xFFFF9B91))
            }
            "PGN Import" -> {
                Text("Paste a PGN from a completed game. The app will replay its move list.")
                OutlinedTextField(pgnInput, { pgnInput = it }, Modifier.fillMaxWidth().heightIn(min = 180.dp), label = { Text("PGN") }, minLines = 7, keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None))
                Button(onClick = {
                    try {
                        val parsed = parsePgn(pgnInput)
                        if (parsed.second.isEmpty()) throw IllegalArgumentException("No moves found")
                        boardFen = parsed.first.last()
                        history = parsed.first
                        sanHistory = parsed.second
                        moveReviews = emptyList()
                        analysisMessage = ""
                        ply = history.lastIndex
                        refresh++; page = "Game review"; message = ""
                    } catch (e: Exception) { message = "Could not replay this PGN. Check its move notation and try again." }
                }, modifier = Modifier.fillMaxWidth()) { Text("Import and review") }
                if (message.isNotBlank()) Text(message, color = Color(0xFFFF9B91))
            }
            "Game review" -> {
                Text("Completed game replay", color = Color.LightGray)
                ChessBoardView(board, null, emptyList(), onSquare = {})
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    OutlinedButton(onClick = { if (ply > 0) { ply--; boardFen = history[ply]; refresh++ } }, enabled = ply > 0) { Text("Previous") }
                    Text("$ply / ${history.lastIndex}", modifier = Modifier.align(Alignment.CenterVertically))
                    OutlinedButton(onClick = { if (ply < history.lastIndex) { ply++; boardFen = history[ply]; refresh++ } }, enabled = ply < history.lastIndex) { Text("Next") }
                }
                Text("Moves", style = MaterialTheme.typography.titleMedium)
                sanHistory.chunked(2).forEachIndexed { index, pair ->
                    Text("${index + 1}. ${pair.joinToString("  ")}", color = if (index * 2 < ply) accent else Color.LightGray)
                }
                Button(
                    onClick = {
                        if (!isAnalysing) {
                            isAnalysing = true
                            analysisMessage = "Starting Stockfish..."
                            moveReviews = emptyList()
                            scope.launch {
                                try {
                                    moveReviews = withContext(Dispatchers.IO) {
                                        analyseCompletedGame(history, sanHistory, depth) { current, total ->
                                            analysisMessage = "Analysing move $current of $total..."
                                        }
                                    }
                                    analysisMessage = "Analysis complete."
                                } catch (error: Exception) {
                                    analysisMessage = error.message ?: "Stockfish analysis failed."
                                } finally {
                                    isAnalysing = false
                                }
                            }
                        }
                    },
                    enabled = !isAnalysing,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(if (isAnalysing) "ANALYSING..." else "ANALYSE COMPLETED GAME")
                }
                if (analysisMessage.isNotBlank()) {
                    Text(analysisMessage, color = if (analysisMessage.contains("failed", true)) Color(0xFFFF9B91) else accent)
                }
                if (moveReviews.isNotEmpty()) {
                    Text("Stockfish feedback", style = MaterialTheme.typography.titleMedium)
                    moveReviews.forEach { review ->
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            colors = CardDefaults.cardColors(containerColor = Color(0xFF202A30)),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text("${review.ply}. ${review.san}", fontWeight = FontWeight.SemiBold)
                                    Text(review.label, color = if (review.label == "Blunder" || review.label == "Mistake") Color(0xFFFF9B91) else accent)
                                }
                                Text("Played: ${review.playedUci}   Best: ${review.bestUci}", color = Color.LightGray)
                                Text("Position eval: ${review.evaluation}   Estimated loss: ${review.lossCp} cp", color = Color(0xFFB4C0C3), style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
                Text("This analysis is for a saved, completed game. It does not provide move suggestions during live online play.", color = Color(0xFF9EAAA9), style = MaterialTheme.typography.bodySmall)
            }
            "Settings" -> {
                Text("Review preferences", style = MaterialTheme.typography.titleLarge)
                Text("Default analysis depth: $depth")
                Slider(depth.toFloat(), { depth = it.toInt() }, valueRange = 6f..24f, steps = 17)
                Text("Candidate lines: $multiPv")
                Slider(multiPv.toFloat(), { multiPv = it.toInt() }, valueRange = 1f..5f, steps = 3)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { Text("Show move arrows"); Switch(arrows, { arrows = it }) }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { Text("Sound effects"); Switch(sound, { sound = it }) }
                Text("Stockfish uses this depth when analysing saved completed games. Higher depth takes longer.", color = Color(0xFF9EAAA9), style = MaterialTheme.typography.bodySmall)
            }
            "About" -> {
                Text("Chess Assist 0.6", style = MaterialTheme.typography.titleLarge)
                Text("A companion for chess practice, position study and completed-game review.")
                Text("Included: interactive legal-move board, FEN import, PGN replay, Stockfish move feedback for completed games, move navigation and review preferences.")
                Text("Not included yet: automatic screen board recognition, evaluation bar and visual move arrows.")
                Text("This app is designed for offline practice and reviewing completed games.")
            }
        }
    }
}

@Composable
private fun MenuCard(title: String, detail: String, action: String, onClick: () -> Unit) {
    Card(onClick = onClick, modifier = Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color(0xFF202A30)), shape = RoundedCornerShape(16.dp)) {
        Row(Modifier.padding(18.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(detail, style = MaterialTheme.typography.bodySmall, color = Color(0xFFB4C0C3))
            }
            Text(action, color = accent, fontSize = 11.sp, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun ChessBoardView(board: Board, selected: String?, legalMoves: List<Move>, onSquare: (String) -> Unit) {
    val destinations = legalMoves.filter { selected != null && it.from.toString() == selected }.map { it.to.toString() }.toSet()
    Column(Modifier.fillMaxWidth().aspectRatio(1f)) {
        for (rank in 8 downTo 1) {
            Row(Modifier.weight(1f)) {
                for (file in 'A'..'H') {
                    val square = "$file$rank"
                    val piece = board.getPiece(Square.valueOf(square))
                    val isLight = ((file - 'A') + rank) % 2 == 1
                    val bg = when {
                        selected == square -> Color(0xFFE6C65C)
                        square in destinations -> Color(0xFFB5C97B)
                        isLight -> boardLight
                        else -> boardDark
                    }
                    Box(Modifier.weight(1f).fillMaxHeight().background(bg).clickable { onSquare(square) }, contentAlignment = Alignment.Center) {
                        if (piece != Piece.NONE) {
                            Text(pieceGlyph(piece), fontSize = 30.sp, color = if (piece.pieceSide.toString() == "WHITE") Color(0xFFF8F6EF) else Color(0xFF202326))
                        }
                        if (file == 'A') Text(rank.toString(), Modifier.align(Alignment.TopStart).padding(2.dp), fontSize = 8.sp, color = Color(0xFF35413B))
                        if (rank == 1) Text(file.toString().lowercase(), Modifier.align(Alignment.BottomEnd).padding(2.dp), fontSize = 8.sp, color = Color(0xFF35413B))
                    }
                }
            }
        }
    }
}

private fun pieceGlyph(piece: Piece): String = when (piece.name) {
    "WHITE_KING" -> "♔"; "WHITE_QUEEN" -> "♕"; "WHITE_ROOK" -> "♖"; "WHITE_BISHOP" -> "♗"; "WHITE_KNIGHT" -> "♘"; "WHITE_PAWN" -> "♙"
    "BLACK_KING" -> "♚"; "BLACK_QUEEN" -> "♛"; "BLACK_ROOK" -> "♜"; "BLACK_BISHOP" -> "♝"; "BLACK_KNIGHT" -> "♞"; "BLACK_PAWN" -> "♟"
    else -> ""
}

private fun parsePgn(source: String): Pair<List<String>, List<String>> {
    var text = source.replace(Regex("(?m)^\\s*\\[[^\\]]*]\\s*$"), " ")
    text = text.replace(Regex("\\{[^}]*}"), " ").replace(Regex(";[^\\n]*"), " ")
    var depth = 0
    val noVariations = buildString {
        for (c in text) {
            if (c == '(') depth++
            else if (c == ')') depth = (depth - 1).coerceAtLeast(0)
            else if (depth == 0) append(c)
        }
    }
    val tokens = noVariations.split(Regex("\\s+")).map { it.trim() }.filter { it.isNotBlank() }
    val board = Board()
    val positions = mutableListOf(board.fen)
    val moves = mutableListOf<String>()
    for (raw in tokens) {
        var token = raw.replace(Regex("^\\d+\\.(\\.\\.)?"), "")
        if (token.isBlank() || token.startsWith("$") || token in listOf("1-0", "0-1", "1/2-1/2", "*")) continue
        token = token.replace(Regex("^[!?]+|[!?]+$"), "")
        if (token.isBlank()) continue
        board.doMove(token)
        moves.add(token)
        positions.add(board.fen)
    }
    return positions to moves
}

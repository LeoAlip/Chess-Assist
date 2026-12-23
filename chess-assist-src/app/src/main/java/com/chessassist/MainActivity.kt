package com.chessassist

import android.os.Bundle
import android.app.Activity
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.provider.Settings
import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.compose.foundation.background
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.border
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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.geometry.Offset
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
    var captureStatus by remember { mutableStateOf("Screen capture is off.") }
    var capturePreview by remember { mutableStateOf<Bitmap?>(null) }
    var recognizedBoard by remember { mutableStateOf<BoardRecognitionResult?>(null) }
    var isRecognizing by remember { mutableStateOf(false) }
    var scanSideToMove by remember { mutableStateOf("w") }
    var isPositionAnalysing by remember { mutableStateOf(false) }
    var positionAnalysis by remember { mutableStateOf<PositionAnalysis?>(null) }
    val context = androidx.compose.ui.platform.LocalContext.current
    val captureLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK && result.data != null) {
            val serviceIntent = Intent(context, ScreenCaptureService::class.java).apply {
                putExtra(ScreenCaptureService.EXTRA_RESULT_CODE, result.resultCode)
                putExtra(ScreenCaptureService.EXTRA_RESULT_DATA, result.data)
            }
            ContextCompat.startForegroundService(context, serviceIntent)
            captureStatus = "Capture permission granted. The floating controller should appear shortly."
        } else {
            captureStatus = "Screen capture permission was cancelled."
        }
    }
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
                MenuCard("Screen capture", "Capture your screen with Android's permission prompt and a floating stop control.", "START") {
                    if (!Settings.canDrawOverlays(context)) {
                        captureStatus = "Allow Chess Assist to display over other apps, then return and tap START again."
                        val settingsIntent = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + context.packageName))
                        context.startActivity(settingsIntent)
                    } else {
                        val manager = context.getSystemService(android.content.Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                        captureLauncher.launch(manager.createScreenCaptureIntent())
                    }
                    page = "Screen Capture"
                }
                MenuCard("Review a position", "Load a FEN position and inspect the board.", "REVIEW") { page = "FEN Import" }
                MenuCard("Review a game", "Paste a PGN game and step through its moves.", "IMPORT PGN") { page = "PGN Import" }
                MenuCard("Settings", "Configure review and analysis preferences.", "SETTINGS") { page = "Settings" }
                MenuCard("About", "App information and feature availability.", "ABOUT") { page = "About" }
                Text("Screen capture, manual board scans and Stockfish overlays are available; scan again after the position changes.", color = Color(0xFF9EAAA9), style = MaterialTheme.typography.bodySmall)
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
            "Screen Capture" -> {
                Text("Screen capture setup", style = MaterialTheme.typography.titleLarge)
                Text("Android will ask you to approve each capture session. Choose Entire screen in Android's system prompt so the board coordinates match the overlay. A persistent notification and floating control indicate when capture is active.", color = Color.LightGray)
                Text(captureStatus, color = accent)
                Button(onClick = {
                    if (!Settings.canDrawOverlays(context)) {
                        captureStatus = "Enable display-over-other-apps permission first."
                        context.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + context.packageName)))
                    } else {
                        val manager = context.getSystemService(android.content.Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                        captureLauncher.launch(manager.createScreenCaptureIntent())
                    }
                }, modifier = Modifier.fillMaxWidth()) { Text("START SCREEN CAPTURE") }
                OutlinedButton(onClick = {
                    context.startService(Intent(context, ScreenCaptureService::class.java).setAction(ScreenCaptureService.ACTION_STOP))
                    captureStatus = "Capture stopped."
                    capturePreview = null
                }, modifier = Modifier.fillMaxWidth()) { Text("STOP CAPTURE") }
                OutlinedButton(onClick = {
                    capturePreview = ScreenCaptureState.copyLatestFrame()
                    captureStatus = if (capturePreview != null) "Latest captured frame loaded below." else "No frame yet. Start capture and wait a moment."
                }, modifier = Modifier.fillMaxWidth()) { Text("REFRESH CAPTURE PREVIEW") }
                OutlinedButton(onClick = {
                    scanSideToMove = if (scanSideToMove == "w") "b" else "w"
                    ScreenCaptureState.sideToMove = scanSideToMove
                }, modifier = Modifier.fillMaxWidth()) {
                    Text("SIDE TO MOVE: " + if (scanSideToMove == "w") "WHITE" else "BLACK")
                }
                Button(
                    onClick = {
                        val frame = ScreenCaptureState.copyLatestFrame()
                        if (frame == null) {
                            captureStatus = "No screen frame available. Start capture and wait a moment."
                        } else if (!isRecognizing) {
                            isRecognizing = true
                            captureStatus = "Searching for a chessboard and recognising its pieces..."
                            scope.launch {
                                try {
                                    recognizedBoard = withContext(Dispatchers.Default) {
                                        BoardRecognizer.recognize(context, frame)
                                    }
                                    captureStatus = if (recognizedBoard == null) {
                                        "No chessboard was detected. Keep the full board visible and try again."
                                    } else if (recognizedBoard!!.reliable) {
                                        "Board recognised. Check the FEN before using the position."
                                    } else {
                                        "A board-like region was found, but some squares are uncertain. Check the result carefully."
                                    }
                                } catch (error: Exception) {
                                    captureStatus = "Recognition failed: " + (error.message ?: "unknown error")
                                } finally {
                                    frame.recycle()
                                    isRecognizing = false
                                }
                            }
                        }
                    },
                    enabled = !isRecognizing,
                    modifier = Modifier.fillMaxWidth()
                ) { Text(if (isRecognizing) "RECOGNISING..." else "RECOGNISE CHESSBOARD") }
                recognizedBoard?.let { result ->
                    Text("Detected position", style = MaterialTheme.typography.titleMedium)
                    Text("Recognition confidence: ${(result.meanConfidence * 100).toInt()}% average · ${(result.minConfidence * 100).toInt()}% weakest square", color = if (result.reliable) accent else Color(0xFFFFC15A))
                    Text("Orientation: ${result.orientation} side at bottom", color = Color.LightGray)
                    Text(result.fen, color = Color(0xFFB4C0C3), style = MaterialTheme.typography.bodySmall)
                    Text("The image cannot reliably reveal whose turn it is or castling rights. Choose whose turn it is before analysis; castling rights are conservatively disabled.", color = Color(0xFFFFC15A), style = MaterialTheme.typography.bodySmall)
                    Button(
                        onClick = {
                            if (!isPositionAnalysing) {
                                isPositionAnalysing = true
                                captureStatus = "Stockfish is analysing the recognised position..."
                                val liveFen = result.placement + " " + scanSideToMove + " - - 0 1"
                                ScreenCaptureState.sideToMove = scanSideToMove
                                ScreenCaptureState.lastPlacement = result.placement
                                scope.launch {
                                    try {
                                        val analysis = withContext(Dispatchers.IO) {
                                            analysePosition(liveFen, depth)
                                        }
                                        val position = Board().apply { loadFromFen(liveFen) }
                                        val highlights = findAttackHighlights(position)
                                        positionAnalysis = analysis
                                        ScreenCaptureState.overlayData = ScreenOverlayData(
                                            boardBounds = result.bounds,
                                            bestMove = analysis.bestMove,
                                            attackers = highlights.first,
                                            threatened = highlights.second,
                                            orientation = result.orientation,
                                            evaluation = analysis.evaluation
                                        )
                                        context.startService(Intent(context, ScreenCaptureService::class.java).setAction(ScreenCaptureService.ACTION_UPDATE_OVERLAY))
                                        captureStatus = "Analysis ready. Switch back to the captured chessboard to see the overlay."
                                    } catch (error: Exception) {
                                        captureStatus = "Stockfish analysis failed: " + (error.message ?: "unknown error")
                                    } finally {
                                        isPositionAnalysing = false
                                    }
                                }
                            }
                        },
                        enabled = !isPositionAnalysing && result.reliable,
                        modifier = Modifier.fillMaxWidth()
                    ) { Text(if (isPositionAnalysing) "ANALYSING..." else "ANALYSE & SHOW BOARD OVERLAY") }
                    positionAnalysis?.let { analysis ->
                        Text("Best move: ${analysis.bestMove}   ·   Evaluation: ${analysis.evaluation}", color = accent)
                        OutlinedButton(onClick = {
                            ScreenCaptureState.overlayData = null
                            context.startService(Intent(context, ScreenCaptureService::class.java).setAction(ScreenCaptureService.ACTION_UPDATE_OVERLAY))
                            positionAnalysis = null
                        }, modifier = Modifier.fillMaxWidth()) { Text("CLEAR BOARD OVERLAY") }
                    }
                    Button(onClick = {
                        val liveFen = result.placement + " " + scanSideToMove + " - - 0 1"
                        boardFen = liveFen
                        history = listOf(liveFen)
                        sanHistory = emptyList()
                        ply = 0
                        refresh++
                        page = "Board"
                    }, modifier = Modifier.fillMaxWidth()) { Text("LOAD RECOGNISED POSITION INTO APP") }
                }
                capturePreview?.let { frame ->
                    Image(bitmap = frame.asImageBitmap(), contentDescription = "Latest screen capture preview", modifier = Modifier.fillMaxWidth(), contentScale = androidx.compose.ui.layout.ContentScale.Fit)
                }
                Text("Recognition runs on-device using an image model. It can misread unfamiliar piece sets or low-contrast boards, so inspect the FEN before trusting it. Side to move and castling rights still need confirmation.", color = Color(0xFFFFC15A), style = MaterialTheme.typography.bodySmall)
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
                val moveBefore = moveReviews.firstOrNull { it.ply == ply + 1 }
                val lastMoveReview = moveReviews.firstOrNull { it.ply == ply }
                ChessBoardView(
                    board, null, emptyList(), onSquare = {},
                    overlayReview = moveBefore,
                    showArrow = arrows,
                    showThreats = true
                )
                if (lastMoveReview != null) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("Move ${lastMoveReview.ply}: ${lastMoveReview.san}", color = Color.LightGray)
                        Text(lastMoveReview.label.uppercase(), color = reviewColor(lastMoveReview.label), fontWeight = FontWeight.Bold)
                    }
                    Text("Evaluation: ${lastMoveReview.evaluation}  ·  Loss: ${lastMoveReview.lossCp} cp", color = Color(0xFFB4C0C3), style = MaterialTheme.typography.bodySmall)
                }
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
                Text("Screen capture, on-device chessboard recognition, one-position Stockfish analysis and a floating arrow/threat overlay are included. Automatic continuous rescanning after every move is still in development.")
                Text("Check the recognition confidence and confirm the side to move before relying on a screen scan.")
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
private fun ChessBoardView(
    board: Board,
    selected: String?,
    legalMoves: List<Move>,
    onSquare: (String) -> Unit,
    overlayReview: MoveReview? = null,
    showArrow: Boolean = true,
    showThreats: Boolean = true
) {
    val destinations = legalMoves.filter { selected != null && it.from.toString() == selected }.map { it.to.toString() }.toSet()
    val (attackingSquares, threatenedSquares) = remember(board.fen) { findAttackHighlights(board) }
    val arrowFrom = overlayReview?.bestUci?.takeIf { it.length >= 4 }?.substring(0, 2)
    val arrowTo = overlayReview?.bestUci?.takeIf { it.length >= 4 }?.substring(2, 4)
    val eval = overlayReview?.evaluation?.let { Regex("[-+]?[0-9]+(?:\\.[0-9]+)?").find(it)?.value?.toFloatOrNull() }
    val whiteEval = eval?.let { if (board.sideToMove.toString() == "WHITE") it else -it } ?: 0f
    val whiteShare = (0.5f + (whiteEval / 10f).coerceIn(-0.5f, 0.5f)).coerceIn(0.02f, 0.98f)

    Box(Modifier.fillMaxWidth().aspectRatio(1f)) {
        Column(Modifier.fillMaxSize()) {
            for (rank in 8 downTo 1) {
                Row(Modifier.weight(1f)) {
                    for (file in 'A'..'H') {
                        val square = "$file$rank"
                        val piece = board.getPiece(Square.valueOf(square))
                        val isLight = ((file - 'A') + rank) % 2 == 0
                        val bg = when {
                            selected == square -> Color(0xFFE6C65C)
                            square in destinations -> Color(0xFFB5C97B)
                            isLight -> boardLight
                            else -> boardDark
                        }
                        val threatColor = when {
                            showThreats && square in threatenedSquares -> Color(0xFFFF5364)
                            showThreats && square in attackingSquares -> Color(0xFF43E69A)
                            else -> Color.Transparent
                        }
                        Box(
                            Modifier.weight(1f).fillMaxHeight().background(bg).clickable { onSquare(square) },
                            contentAlignment = Alignment.Center
                        ) {
                            if (piece != Piece.NONE) {
                                Text(pieceGlyph(piece), fontSize = 30.sp, color = if (piece.pieceSide.toString() == "WHITE") Color(0xFFF8F6EF) else Color(0xFF202326))
                            }
                            if (threatColor != Color.Transparent) {
                                Box(
                                    Modifier.fillMaxSize().padding(3.dp)
                                        .border(5.dp, threatColor.copy(alpha = 0.22f), RoundedCornerShape(6.dp))
                                        .border(1.8.dp, threatColor.copy(alpha = 0.95f), RoundedCornerShape(6.dp))
                                )
                            }
                            if (file == 'A') Text(rank.toString(), Modifier.align(Alignment.TopStart).padding(2.dp), fontSize = 8.sp, color = Color(0xFF35413B))
                            if (rank == 1) Text(file.toString().lowercase(), Modifier.align(Alignment.BottomEnd).padding(2.dp), fontSize = 8.sp, color = Color(0xFF35413B))
                        }
                    }
                }
            }
        }

        Canvas(Modifier.fillMaxSize()) {
            if (overlayReview != null) {
                drawRect(Color(0xFF202326).copy(alpha = 0.9f), topLeft = Offset(0f, 0f), size = androidx.compose.ui.geometry.Size(5.dp.toPx(), size.height))
                drawRect(Color(0xFFF1F0E8), topLeft = Offset(0f, size.height * (1f - whiteShare)), size = androidx.compose.ui.geometry.Size(5.dp.toPx(), size.height * whiteShare))
            }

            if (showArrow && arrowFrom != null && arrowTo != null) {
                fun center(uci: String): Offset? {
                    if (uci.length != 2 || uci[0] !in 'a'..'h' || uci[1] !in '1'..'8') return null
                    val x = (uci[0] - 'a' + 0.5f) * size.width / 8f
                    val y = (8 - uci[1].digitToInt() + 0.5f) * size.height / 8f
                    return Offset(x, y)
                }
                val from = center(arrowFrom)
                val to = center(arrowTo)
                if (from != null && to != null) {
                    val dx = to.x - from.x
                    val dy = to.y - from.y
                    val length = kotlin.math.sqrt(dx * dx + dy * dy).coerceAtLeast(1f)
                    val ux = dx / length
                    val uy = dy / length
                    val tip = Offset(to.x - ux * 13.dp.toPx(), to.y - uy * 13.dp.toPx())
                    val back = Offset(tip.x - ux * 17.dp.toPx(), tip.y - uy * 17.dp.toPx())
                    val perp = Offset(-uy * 9.dp.toPx(), ux * 9.dp.toPx())
                    val blue = Color(0xFF32D8FF)
                    drawLine(blue.copy(alpha = 0.22f), from, tip, strokeWidth = 13.dp.toPx(), cap = StrokeCap.Round)
                    drawLine(blue.copy(alpha = 0.96f), from, tip, strokeWidth = 4.dp.toPx(), cap = StrokeCap.Round)
                    drawLine(blue, tip, Offset(back.x + perp.x, back.y + perp.y), strokeWidth = 4.dp.toPx(), cap = StrokeCap.Round)
                    drawLine(blue, tip, Offset(back.x - perp.x, back.y - perp.y), strokeWidth = 4.dp.toPx(), cap = StrokeCap.Round)
                }
            }
        }
    }
}

private fun reviewColor(label: String): Color = when (label.lowercase()) {
    "blunder", "mistake", "miss" -> Color(0xFFFF6472)
    "inaccuracy" -> Color(0xFFFFC15A)
    "brilliant", "great", "best move", "excellent" -> Color(0xFF42E6A0)
    else -> Color(0xFFB8D5C2)
}

private fun findAttackHighlights(board: Board): Pair<Set<String>, Set<String>> {
    val attackers = mutableSetOf<String>()
    val threatened = mutableSetOf<String>()
    fun pieceAt(file: Int, rank: Int): Piece {
        if (file !in 0..7 || rank !in 1..8) return Piece.NONE
        return board.getPiece(Square.valueOf(('A' + file).toString() + rank))
    }
    fun isWhite(piece: Piece) = piece != Piece.NONE && piece.pieceSide.toString() == "WHITE"
    fun markTarget(fromFile: Int, fromRank: Int, toFile: Int, toRank: Int) {
        val target = pieceAt(toFile, toRank)
        if (target != Piece.NONE && isWhite(target) != isWhite(pieceAt(fromFile, fromRank))) {
            attackers.add(('A' + fromFile).toString() + fromRank.toString())
            threatened.add(('A' + toFile).toString() + toRank.toString())
        }
    }
    for (rank in 1..8) for (file in 0..7) {
        val piece = pieceAt(file, rank)
        if (piece == Piece.NONE) continue
        val kind = piece.name.substringAfter('_')
        val white = isWhite(piece)
        when (kind) {
            "PAWN" -> {
                val nextRank = rank + if (white) 1 else -1
                for (df in listOf(-1, 1)) {
                    val target = pieceAt(file + df, nextRank)
                    if (target != Piece.NONE && isWhite(target) != white) {
                        attackers.add(('A' + file).toString() + rank.toString())
                        threatened.add(('A' + file + df).toString() + nextRank.toString())
                    }
                }
            }
            "KNIGHT", "KING" -> {
                val offsets = if (kind == "KNIGHT") listOf(
                    1 to 2, 2 to 1, 2 to -1, 1 to -2, -1 to -2, -2 to -1, -2 to 1, -1 to 2
                ) else listOf(-1 to -1, 0 to -1, 1 to -1, -1 to 0, 1 to 0, -1 to 1, 0 to 1, 1 to 1)
                offsets.forEach { (df, dr) ->
                    val target = pieceAt(file + df, rank + dr)
                    if (target != Piece.NONE && isWhite(target) != white) {
                        attackers.add(('A' + file).toString() + rank.toString())
                        threatened.add(('A' + file + df).toString() + (rank + dr).toString())
                    }
                }
            }
            else -> {
                val directions = when (kind) {
                    "BISHOP" -> listOf(-1 to -1, 1 to -1, -1 to 1, 1 to 1)
                    "ROOK" -> listOf(-1 to 0, 1 to 0, 0 to -1, 0 to 1)
                    else -> listOf(-1 to -1, 1 to -1, -1 to 1, 1 to 1, -1 to 0, 1 to 0, 0 to -1, 0 to 1)
                }
                directions.forEach { (df, dr) ->
                    var f = file + df
                    var r = rank + dr
                    while (f in 0..7 && r in 1..8) {
                        markTarget(file, rank, f, r)
                        if (pieceAt(f, r) != Piece.NONE) break
                        f += df
                        r += dr
                    }
                }
            }
        }
    }
    return attackers to threatened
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

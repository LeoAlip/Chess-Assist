package com.chessassist

import android.content.Context
import android.graphics.Bitmap
import android.graphics.RectF
import com.github.bhlangonijr.chesslib.Board
import com.github.bhlangonijr.chesslib.Piece
import com.github.bhlangonijr.chesslib.Square
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import java.io.File
import java.io.FileOutputStream
import java.nio.FloatBuffer
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

data class BoardRecognitionResult(
    val placement: String,
    val fen: String,
    val bounds: RectF,
    val minConfidence: Float,
    val meanConfidence: Float,
    val reliable: Boolean,
    val orientation: String
)

/**
 * On-device recognizer for flat 2D chessboards in screenshots.
 *
 * Board geometry is found from the alternating square-background pattern.
 * Each square is then classified by the MIT-licensed Fenshot chess-tiles-v2
 * ONNX model. The side to move and castling rights cannot be read reliably
 * from piece pixels, so the returned FEN uses white to move and no castling
 * rights; callers must let the user correct those fields.
 */
object BoardRecognizer {
    private const val MODEL_ASSET = "chess-tiles-v2.onnx"
    private const val LABELS = "1KQRBNPkqrbnp"
    private const val INPUT_NAME = "tiles"
    private const val OUTPUT_NAME = "probs"
    private const val BOARD_SIZE = 256
    private const val TILE_SIZE = 32
    private const val CONFIDENCE_FLOOR = 0.70f

    @Volatile private var session: OrtSession? = null
    private val environment: OrtEnvironment by lazy { OrtEnvironment.getEnvironment() }

    fun recognize(context: Context, source: Bitmap): BoardRecognitionResult? {
        val bitmap = if (source.config == Bitmap.Config.ARGB_8888) source else source.copy(Bitmap.Config.ARGB_8888, false)
        val width = bitmap.width
        val height = bitmap.height
        if (width < 240 || height < 240) return null

        val pixels = IntArray(width * height)
        bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
        val gray = IntArray(pixels.size) { i ->
            val color = pixels[i]
            (0.299f * ((color shr 16) and 255) + 0.587f * ((color shr 8) and 255) + 0.114f * (color and 255)).toInt()
        }
        val bounds = detectBoard(gray, width, height) ?: return null
        val input = extractTiles(gray, width, bounds)
        val probabilities = classify(context, input)
        val names = CharArray(64)
        val confidence = FloatArray(64)
        for (i in 0 until 64) {
            var bestIndex = 0
            var bestValue = Float.NEGATIVE_INFINITY
            for (c in 0 until 13) {
                val value = probabilities[i * 13 + c]
                if (value > bestValue) {
                    bestValue = value
                    bestIndex = c
                }
            }
            names[i] = LABELS[bestIndex]
            confidence[i] = bestValue
        }

        var placement = compressPlacement(names)
        val orientation = resolveOrientation(placement)
        placement = orientation.first
        val minConfidence = confidence.minOrNull() ?: 0f
        val meanConfidence = confidence.average().toFloat()
        val fen = "$placement w - - 0 1"
        val plausible = placement.count { it == 'K' } == 1 && placement.count { it == 'k' } == 1
        return BoardRecognitionResult(
            placement = placement,
            fen = fen,
            bounds = RectF(bounds.left.toFloat(), bounds.top.toFloat(), bounds.right.toFloat(), bounds.bottom.toFloat()),
            minConfidence = minConfidence,
            meanConfidence = meanConfidence,
            reliable = minConfidence >= CONFIDENCE_FLOOR && plausible,
            orientation = orientation.second
        )
    }

    private data class BoardBox(val left: Int, val top: Int, val right: Int, val bottom: Int)

    /**
     * Searches square candidates using the signed checkerboard correlation of
     * the 64 square-background samples. Corner samples avoid most piece pixels.
     * This is intentionally conservative: no confident pattern means no board.
     */
    private fun detectBoard(gray: IntArray, width: Int, height: Int): BoardBox? {
        val shortest = min(width, height)
        val minTile = max(30, shortest / 20)
        val maxTile = shortest / 8
        if (maxTile < minTile) return null
        val sizeStep = max(2, (maxTile - minTile) / 36)
        var bestScore = 0.0
        var best: BoardBox? = null

        var tile = minTile
        while (tile <= maxTile) {
            val side = tile * 8
            if (side <= width && side <= height) {
                val positionStep = max(4, tile / 4)
                var top = 0
                while (top + side <= height) {
                    var left = 0
                    while (left + side <= width) {
                        val score = checkerScore(gray, width, left, top, tile)
                        if (score > bestScore) {
                            bestScore = score
                            best = BoardBox(left, top, left + side, top + side)
                        }
                        left += positionStep
                    }
                    top += positionStep
                }
            }
            tile += sizeStep
        }
        if (bestScore < 0.22) return null

        // Refine the winning candidate by testing nearby offsets and tile sizes.
        val initial = best ?: return null
        val tileSize = (initial.right - initial.left) / 8
        var refined = initial
        var refinedScore = bestScore
        for (dt in -2..2) {
            val candidateTile = tileSize + dt
            if (candidateTile < minTile || candidateTile > maxTile) continue
            val side = candidateTile * 8
            for (dy in -tileSize / 5..tileSize / 5 step max(1, tileSize / 20)) {
                for (dx in -tileSize / 5..tileSize / 5 step max(1, tileSize / 20)) {
                    val x = initial.left + dx
                    val y = initial.top + dy
                    if (x < 0 || y < 0 || x + side > width || y + side > height) continue
                    val score = checkerScore(gray, width, x, y, candidateTile)
                    if (score > refinedScore) {
                        refinedScore = score
                        refined = BoardBox(x, y, x + side, y + side)
                    }
                }
            }
        }
        return if (refinedScore >= 0.22) refined else null
    }

    private fun checkerScore(gray: IntArray, imageWidth: Int, left: Int, top: Int, tile: Int): Double {
        var lightSum = 0.0
        var darkSum = 0.0
        var lightCount = 0
        var darkCount = 0
        val samples = intArrayOf(tile * 18 / 100, tile * 82 / 100)
        for (row in 0 until 8) {
            for (col in 0 until 8) {
                var sum = 0
                var count = 0
                for (sy in samples) for (sx in samples) {
                    val x = (left + col * tile + sx).coerceIn(0, imageWidth - 1)
                    val y = (top + row * tile + sy).coerceAtLeast(0)
                    val index = y * imageWidth + x
                    if (index in gray.indices) {
                        sum += gray[index]
                        count++
                    }
                }
                if (count == 0) continue
                val value = sum.toDouble() / count
                if ((row + col) % 2 == 0) {
                    lightSum += value
                    lightCount++
                } else {
                    darkSum += value
                    darkCount++
                }
            }
        }
        if (lightCount == 0 || darkCount == 0) return 0.0
        val difference = abs(lightSum / lightCount - darkSum / darkCount)
        if (difference < 10.0) return 0.0
        // Use both colour separation and correlation with the checker pattern.
        val mean = (lightSum + darkSum) / (lightCount + darkCount)
        var signed = 0.0
        var variance = 0.0
        for (row in 0 until 8) for (col in 0 until 8) {
            var sum = 0
            var count = 0
            for (sy in samples) for (sx in samples) {
                val x = left + col * tile + sx
                val y = top + row * tile + sy
                val index = y * imageWidth + x
                if (x >= 0 && x < imageWidth && y >= 0 && index in gray.indices) {
                    sum += gray[index]
                    count++
                }
            }
            if (count == 0) continue
            val delta = sum.toDouble() / count - mean
            val parity = if ((row + col) % 2 == 0) 1.0 else -1.0
            signed += parity * delta
            variance += delta * delta
        }
        val correlation = abs(signed) / sqrt((64.0 * variance).coerceAtLeast(1.0))
        val contrastFactor = (difference / 42.0).coerceAtMost(1.0)
        return correlation * contrastFactor
    }

    private fun extractTiles(gray: IntArray, imageWidth: Int, box: BoardBox): FloatArray {
        val input = FloatArray(64 * TILE_SIZE * TILE_SIZE)
        val side = box.right - box.left
        for (rank in 0 until 8) {
            for (file in 0 until 8) {
                val tileIndex = rank * 8 + file // A1 first
                val sourceRow = 7 - rank // bitmap starts at rank 8
                for (y in 0 until TILE_SIZE) {
                    for (x in 0 until TILE_SIZE) {
                        val boardX = (file * TILE_SIZE + x + 0.5f) * side / BOARD_SIZE
                        val boardY = (sourceRow * TILE_SIZE + y + 0.5f) * side / BOARD_SIZE
                        val px = (box.left + boardX.toInt()).coerceIn(0, imageWidth - 1)
                        val py = (box.top + boardY.toInt()).coerceAtLeast(0)
                        val value = gray[(py * imageWidth + px).coerceIn(0, gray.lastIndex)]
                        input[tileIndex * TILE_SIZE * TILE_SIZE + y * TILE_SIZE + x] = value / 255f
                    }
                }
            }
        }
        return input
    }

    private fun classify(context: Context, input: FloatArray): FloatArray {
        val ortSession = session ?: synchronized(this) {
            session ?: run {
                val model = File(context.cacheDir, MODEL_ASSET)
                if (!model.exists() || model.length() == 0L) {
                    context.assets.open(MODEL_ASSET).use { source ->
                        FileOutputStream(model).use { target -> source.copyTo(target) }
                    }
                }
                val options = OrtSession.SessionOptions()
                options.setIntraOpNumThreads(2)
                environment.createSession(model.absolutePath, options).also { session = it }
            }
        }
        val tensor = OnnxTensor.createTensor(
            environment,
            FloatBuffer.wrap(input),
            longArrayOf(64, 1024)
        )
        tensor.use { inputTensor ->
            ortSession.run(mapOf(INPUT_NAME to inputTensor)).use { result ->
                val output = result.get(OUTPUT_NAME).get() as OnnxTensor
                output.use { outputTensor ->
                    val values = FloatArray(64 * 13)
                    outputTensor.floatBuffer.get(values)
                    return values
                }
            }
        }
    }

    private fun compressPlacement(names: CharArray): String {
        val ranks = mutableListOf<String>()
        for (rank in 7 downTo 0) {
            val row = StringBuilder()
            var empty = 0
            for (file in 0 until 8) {
                val piece = names[rank * 8 + file]
                if (piece == '1') {
                    empty++
                } else {
                    if (empty > 0) {
                        row.append(empty)
                        empty = 0
                    }
                    row.append(piece)
                }
            }
            if (empty > 0) row.append(empty)
            ranks += row.toString()
        }
        return ranks.joinToString("/")
    }

    private fun resolveOrientation(placement: String): Pair<String, String> {
        fun pawnMeans(value: String): Pair<Double?, Double?> {
            val white = mutableListOf<Int>()
            val black = mutableListOf<Int>()
            value.split("/").forEachIndexed { index, row ->
                val rank = 8 - index
                row.forEach { piece ->
                    if (piece == 'P') white += rank
                    if (piece == 'p') black += rank
                }
            }
            return Pair(white.takeIf { it.isNotEmpty() }?.average(), black.takeIf { it.isNotEmpty() }?.average())
        }
        val (white, black) = pawnMeans(placement)
        if (white != null && black != null && white > black) {
            val rotated = placement.split("/").reversed().joinToString("/") { it.reversed() }
            return rotated to "black"
        }
        return placement to "white"
    }
}

fun computeAttackHighlights(fen: String): Pair<Set<String>, Set<String>> {
    val board = Board().apply { loadFromFen(fen) }
    val attackers = mutableSetOf<String>()
    val threatened = mutableSetOf<String>()
    fun pieceAt(file: Int, rank: Int): Piece {
        if (file !in 0..7 || rank !in 1..8) return Piece.NONE
        return board.getPiece(Square.valueOf(('A' + file).toString() + rank))
    }
    fun isWhite(piece: Piece) = piece != Piece.NONE && piece.pieceSide.toString() == "WHITE"
    for (rank in 1..8) for (file in 0..7) {
        val piece = pieceAt(file, rank)
        if (piece == Piece.NONE) continue
        val white = isWhite(piece)
        val kind = piece.name.substringAfter('_')
        fun mark(df: Int, dr: Int) {
            val tf = file + df
            val tr = rank + dr
            val target = pieceAt(tf, tr)
            if (target != Piece.NONE && isWhite(target) != white) {
                attackers.add(('A' + file).toString() + rank)
                threatened.add(('A' + tf).toString() + tr)
            }
        }
        when (kind) {
            "PAWN" -> {
                val direction = if (white) 1 else -1
                mark(-1, direction)
                mark(1, direction)
            }
            "KNIGHT", "KING" -> {
                val offsets = if (kind == "KNIGHT") {
                    listOf(1 to 2, 2 to 1, 2 to -1, 1 to -2, -1 to -2, -2 to -1, -2 to 1, -1 to 2)
                } else {
                    listOf(-1 to -1, 0 to -1, 1 to -1, -1 to 0, 1 to 0, -1 to 1, 0 to 1, 1 to 1)
                }
                offsets.forEach { (df, dr) -> mark(df, dr) }
            }
            else -> {
                val directions = when (kind) {
                    "BISHOP" -> listOf(-1 to -1, 1 to -1, -1 to 1, 1 to 1)
                    "ROOK" -> listOf(-1 to 0, 1 to 0, 0 to -1, 0 to 1)
                    else -> listOf(-1 to -1, 1 to -1, -1 to 1, 1 to 1, -1 to 0, 1 to 0, 0 to -1, 0 to 1)
                }
                directions.forEach { (df, dr) ->
                    var tf = file + df
                    var tr = rank + dr
                    while (tf in 0..7 && tr in 1..8) {
                        mark(tf - file, tr - rank)
                        if (pieceAt(tf, tr) != Piece.NONE) break
                        tf += df
                        tr += dr
                    }
                }
            }
        }
    }
    return attackers to threatened
}


/** Restrict green attacking outlines to opponent pieces and red outlines to the user's pieces. */
fun computeAttackHighlightsForSide(fen: String, userSide: String): Pair<Set<String>, Set<String>> {
    val all = computeAttackHighlights(fen)
    val rows = fen.substringBefore(' ').split("/")
    val pieces = HashMap<String, Char>()
    rows.forEachIndexed { rowIndex, row ->
        var file = 0
        val rank = 8 - rowIndex
        row.forEach { ch ->
            if (ch.isDigit()) file += ch.digitToInt()
            else {
                if (file in 0..7) pieces[('a' + file) + rank.toString()] = ch
                file++
            }
        }
    }
    val userIsWhite = userSide == "w"
    val opponentAttackers = all.first.filter { square ->
        val piece = pieces[square.lowercase()]
        piece != null && piece.isUpperCase() != userIsWhite
    }
    val userThreatened = all.second.filter { square ->
        val piece = pieces[square.lowercase()]
        piece != null && piece.isUpperCase() == userIsWhite
    }
    return opponentAttackers.toSet() to userThreatened.toSet()
}


/** True only when the move starts from a piece belonging to the selected player. */
fun bestMoveStartsForSide(fen: String, bestMove: String, userSide: String): Boolean {
    if (bestMove.length < 4 || userSide !in setOf("w", "b")) return false
    return try {
        val board = Board().apply { loadFromFen(fen) }
        val from = Square.valueOf(bestMove.substring(0, 2).uppercase())
        val piece = board.getPiece(from)
        piece != Piece.NONE && (piece.pieceSide.toString() == "WHITE") == (userSide == "w")
    } catch (_: Exception) {
        false
    }
}

/** Detect a single legal ply between two recognized placements; returns the next side to move. */
fun inferNextSideToMove(previousPlacement: String, currentPlacement: String): String? {
    for (mover in listOf("w", "b")) {
        try {
            val before = Board().apply { loadFromFen("$previousPlacement $mover - - 0 1") }
            for (move in before.legalMoves()) {
                val after = Board().apply { loadFromFen("$previousPlacement $mover - - 0 1") }
                after.doMove(move)
                if (after.fen.substringBefore(' ') == currentPlacement) {
                    return if (mover == "w") "b" else "w"
                }
            }
        } catch (_: Exception) {
            // An incomplete or transient screenshot is not a legal position transition.
        }
    }
    return null
}

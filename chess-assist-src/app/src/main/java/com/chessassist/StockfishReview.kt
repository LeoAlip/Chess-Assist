package com.chessassist

import com.github.bhlangonijr.chesslib.Board
import com.github.bhlangonijr.chesslib.Piece
import fr.axl_lvy.stockfish_multiplatform.Score
import fr.axl_lvy.stockfish_multiplatform.getStockfish

data class PositionAnalysis(val bestMove: String, val evaluation: String, val centipawns: Int)

data class MoveReview(
    val ply: Int,
    val san: String,
    val playedUci: String,
    val bestUci: String,
    val evaluation: String,
    val lossCp: Int,
    val label: String
)

suspend fun analysePosition(fen: String, depth: Int): PositionAnalysis {
    val engine = getStockfish()
    engine.setOption("Threads", "2")
    engine.setOption("Hash", "64")
    engine.setPosition(fen = fen)
    val result = engine.search(depth = depth)
    val info = result.info.lastOrNull { it.multiPV == null || it.multiPV == 1 }
    val score = scoreAsCentipawns(info?.score)
    return PositionAnalysis(
        bestMove = result.bestMove,
        evaluation = formatEvaluation(score),
        centipawns = score
    )
}

suspend fun analyseCompletedGame(
    positions: List<String>,
    sanMoves: List<String>,
    depth: Int,
    onProgress: (Int, Int) -> Unit = { _, _ -> }
): List<MoveReview> {
    require(positions.size == sanMoves.size + 1) { "PGN position history is incomplete." }
    val engine = getStockfish()
    engine.setOption("Threads", "2")
    engine.setOption("Hash", "64")

    val reviews = mutableListOf<MoveReview>()
    for (index in sanMoves.indices) {
        val beforeFen = positions[index]
        val afterFen = positions[index + 1]
        val played = findUciMove(beforeFen, afterFen)
            ?: throw IllegalStateException("Could not identify move " + (index + 1) + " from the PGN.")

        engine.setPosition(fen = beforeFen)
        val before = engine.search(depth = depth)
        val beforeScore = scoreAsCentipawns(
            before.info.lastOrNull { it.multiPV == null || it.multiPV == 1 }?.score
        )

        engine.setPosition(fen = afterFen)
        val after = engine.search(depth = depth)
        val afterScore = scoreAsCentipawns(
            after.info.lastOrNull { it.multiPV == null || it.multiPV == 1 }?.score
        )

        val loss = (beforeScore + afterScore).coerceAtLeast(0)
        val label = when {
            played == before.bestMove -> "Best move"
            loss <= 20 -> "Excellent"
            loss <= 50 -> "Good"
            loss <= 100 -> "Inaccuracy"
            loss <= 200 -> "Mistake"
            else -> "Blunder"
        }
        reviews += MoveReview(
            ply = index + 1,
            san = sanMoves[index],
            playedUci = played,
            bestUci = before.bestMove,
            evaluation = formatEvaluation(beforeScore),
            lossCp = loss,
            label = label
        )
        onProgress(index + 1, sanMoves.size)
    }
    return reviews
}

private fun findUciMove(beforeFen: String, afterFen: String): String? {
    val before = Board().apply { loadFromFen(beforeFen) }
    for (candidate in before.legalMoves()) {
        val test = Board().apply { loadFromFen(beforeFen) }
        test.doMove(candidate)
        if (test.fen == afterFen) {
            return candidate.from.toString().lowercase() +
                candidate.to.toString().lowercase() +
                if (candidate.promotion != Piece.NONE) candidate.promotion.toString().last().lowercase() else ""
        }
    }
    return null
}

private fun scoreAsCentipawns(score: Score?): Int = when (score) {
    is Score.Cp -> score.centipawns
    is Score.Mate -> if (score.moves >= 0) 10000 - score.moves else -10000 - score.moves
    null -> 0
}

private fun formatEvaluation(score: Int): String =
    if (kotlin.math.abs(score) >= 9900) {
        if (score > 0) "Mate for mover" else "Mate against mover"
    } else {
        val pawns = score / 100.0
        (if (pawns > 0) "+" else "") + String.format(java.util.Locale.US, "%.2f", pawns)
    }

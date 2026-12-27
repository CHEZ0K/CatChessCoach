package ru.chezok.catchess.core.chess

/**
 * Zero-allocation Perft (performance test) and divide utility for verifying move
 * generation and make/unmake correctness against Chess Programming Wiki reference counts.
 */
object PerftRunner {
    /**
     * Counts all leaf nodes at exactly [depth] plies from [position].
     * Leaves [position] restored to its original state upon return.
     */
    fun perft(position: Position, depth: Int): Long {
        require(depth >= 0) { "Perft depth must be >= 0, got $depth" }
        if (depth == 0) return 1L
        val moveBuffer = IntArray((depth + 1) * Position.MAX_MOVES_PER_POSITION)
        val undoStack = Array(depth + 1) { UndoState() }
        return perftRecursive(position, depth, 0, moveBuffer, undoStack)
    }

    /**
     * Returns a sorted map of UCI move -> subtree node count at [depth] plies.
     * Leaves [position] restored to its original state upon return.
     */
    fun divide(position: Position, depth: Int): Map<String, Long> {
        require(depth >= 1) { "Divide depth must be >= 1, got $depth" }
        val moveBuffer = IntArray((depth + 1) * Position.MAX_MOVES_PER_POSITION)
        val undoStack = Array(depth + 1) { UndoState() }
        val count = position.generateLegalMoves(moveBuffer, 0)
        val breakdown = sortedMapOf<String, Long>()
        val undo = undoStack[0]

        for (i in 0 until count) {
            val move = Move(moveBuffer[i])
            position.makeMove(move, undo)
            val subNodes = if (depth == 1) {
                1L
            } else {
                perftRecursive(position, depth - 1, Position.MAX_MOVES_PER_POSITION, moveBuffer, undoStack)
            }
            position.unmakeMove(move, undo)
            breakdown[move.toUci()] = subNodes
        }
        return breakdown
    }

    private fun perftRecursive(
        position: Position,
        depth: Int,
        offset: Int,
        moveBuffer: IntArray,
        undoStack: Array<UndoState>
    ): Long {
        val count = position.generateLegalMoves(moveBuffer, offset)
        if (depth == 1) return count.toLong()
        val undo = undoStack[depth]
        val nextOffset = offset + Position.MAX_MOVES_PER_POSITION
        var nodes = 0L
        for (i in 0 until count) {
            val move = Move(moveBuffer[offset + i])
            position.makeMove(move, undo)
            nodes += perftRecursive(position, depth - 1, nextOffset, moveBuffer, undoStack)
            position.unmakeMove(move, undo)
        }
        return nodes
    }
}

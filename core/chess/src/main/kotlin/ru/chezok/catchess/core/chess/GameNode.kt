package ru.chezok.catchess.core.chess

/**
 * Parsed `[%eval ...]` annotation embedded inside a PGN comment.
 */
data class EvalAnnotation(
    val cp: Int? = null,
    val mate: Int? = null
)

/**
 * Node in a chess game tree supporting nested variations, NAGs, comments,
 * and embedded Chess.com/Lichess annotations (`[%eval ...]`, `[%clk ...]`, etc.).
 */
class GameNode(
    val move: Move? = null,
    val san: String? = null,
    val uci: String? = null,
    val ply: Int = 0,
    val fen: String,
    val parent: GameNode? = null,
    val children: MutableList<GameNode> = mutableListOf(),
    val nags: MutableList<Int> = mutableListOf(),
    var comment: String? = null,
    var evalAnnotation: EvalAnnotation? = null,
    var clockSeconds: Double? = null,
    val embeddedAnnotations: MutableMap<String, String> = mutableMapOf(),
    var isBook: Boolean = false
) {
    /** Main continuation (first child node). */
    val mainlineChild: GameNode? get() = children.firstOrNull()

    /** Alternative variations branching after the same position. */
    val variations: List<GameNode> get() = if (children.size > 1) children.drop(1) else emptyList()

    /** Appends a new child node for [move]. */
    fun addChild(move: Move, san: String, nextFen: String): GameNode {
        val node = GameNode(
            move = move,
            san = san,
            uci = move.toUci(),
            ply = ply + 1,
            fen = nextFen,
            parent = this
        )
        children.add(node)
        return node
    }

    /** Returns an existing child matching [move] UCI, or creates and appends a new one. */
    fun findOrAddChild(move: Move, san: String, nextFen: String): GameNode {
        val moveUci = move.toUci()
        children.firstOrNull { it.uci == moveUci }?.let { return it }
        return addChild(move, san, nextFen)
    }

    /** Collects the mainline nodes from this node to the end of the main continuation. */
    fun mainlineNodes(): List<GameNode> {
        val result = ArrayList<GameNode>()
        var cursor: GameNode? = this
        while (cursor != null) {
            result.add(cursor)
            cursor = cursor.mainlineChild
        }
        return result
    }
}

/**
 * Parsed PGN game with headers, recursive move tree, termination marker, and warnings.
 */
data class PgnGame(
    val headers: Map<String, String>,
    val root: GameNode,
    val termination: GameTermination,
    val initialFen: String,
    val warnings: List<String> = emptyList()
) {
    val result: String get() = termination.pgnToken

    fun mainlineNodes(): List<GameNode> = root.mainlineNodes()

    fun mainlineSans(): List<String> = root.mainlineNodes().drop(1).mapNotNull { it.san }

    fun mainlineUcis(): List<String> = root.mainlineNodes().drop(1).mapNotNull { it.uci }
}

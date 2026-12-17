package ru.chezok.catchess

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import org.json.JSONArray
import org.json.JSONObject

class SettingsStore(context: Context) {
    private val prefs = context.getSharedPreferences("catchess_settings", Context.MODE_PRIVATE)

    fun load(): AppSettings = AppSettings(
        showLegalMoves = prefs.getBoolean("showLegalMoves", true),
        showHintArrows = prefs.getBoolean("showHintArrows", false),
        showThreatArrows = prefs.getBoolean("showThreatArrows", false),
        showEvalBar = prefs.getBoolean("showEvalBar", true),
        showMoveComments = prefs.getBoolean("showMoveComments", true),
        botMode = prefs.getString("botMode", "HUMANIZED") ?: "HUMANIZED",
        botElo = prefs.getInt("botElo", 1200),
        botUnlimited = prefs.getBoolean("botUnlimited", false),
        botSkillLevel = prefs.getInt("botSkillLevel", 6),
        botDepth = prefs.getInt("botDepth", 10),
        botMoveTimeMs = prefs.getInt("botMoveTimeMs", 900),
        botBookMaxPly = prefs.getInt("botBookMaxPly", 8),
        botHumanNoise = prefs.getFloat("botHumanNoise", 1.0f),
        playerSide = prefs.getString("playerSide", "WHITE") ?: "WHITE",
        engineThreads = prefs.getInt("engineThreads", 4),
        engineHashMb = prefs.getInt("engineHashMb", 256),
        analysisDepth = prefs.getInt("analysisDepth", 13),
        analysisMoveTimeMs = prefs.getInt("analysisMoveTimeMs", 1200),
        analysisMultiPv = prefs.getInt("analysisMultiPv", 2),
        deterministicAnalysis = prefs.getBoolean("deterministicAnalysis", true),
        computeThreats = prefs.getBoolean("computeThreats", true),
        moveOverheadMs = prefs.getInt("moveOverheadMs", 30),
        slowMover = prefs.getInt("slowMover", 100),
        ponderEnabled = prefs.getBoolean("ponderEnabled", false),
        showWdl = prefs.getBoolean("showWdl", true),
        syzygyPath = prefs.getString("syzygyPath", "") ?: "",
        syzygyProbeDepth = prefs.getInt("syzygyProbeDepth", 1),
        syzygyProbeLimit = prefs.getInt("syzygyProbeLimit", 5),
        customUciCommands = prefs.getString("customUciCommands", "") ?: "",
        boardTheme = prefs.getString("boardTheme", "GLASS") ?: "GLASS",
        useExternalSkin = prefs.getBoolean("useExternalSkin", true),
        skinPieceCropSquare = prefs.getBoolean("skinPieceCropSquare", true),
        coordLightHex = prefs.getString("coordLightHex", "#B9B9B9") ?: "#B9B9B9",
        coordDarkHex = prefs.getString("coordDarkHex", "#636363") ?: "#636363",
        highlightHex = prefs.getString("highlightHex", "#6D90A6") ?: "#6D90A6",
        backgroundUri = prefs.getString("backgroundUri", null),
        backgroundDim = prefs.getFloat("backgroundDim", 0.25f),
        activeCoachId = prefs.getLong("activeCoachId", 1L),
        apiKey = prefs.getString("apiKey", "") ?: "",
        apiEndpoint = prefs.getString(
            "apiEndpoint",
            "https://generativelanguage.googleapis.com/v1beta/interactions"
        ) ?: "https://generativelanguage.googleapis.com/v1beta/interactions",
        apiModel = prefs.getString("apiModel", "gemini-3.5-flash-lite") ?: "gemini-3.5-flash-lite"
    )

    fun save(s: AppSettings) {
        prefs.edit()
            .putBoolean("showLegalMoves", s.showLegalMoves)
            .putBoolean("showHintArrows", s.showHintArrows)
            .putBoolean("showThreatArrows", s.showThreatArrows)
            .putBoolean("showEvalBar", s.showEvalBar)
            .putBoolean("showMoveComments", s.showMoveComments)
            .putString("botMode", s.botMode)
            .putInt("botElo", s.botElo)
            .putBoolean("botUnlimited", s.botUnlimited)
            .putInt("botSkillLevel", s.botSkillLevel)
            .putInt("botDepth", s.botDepth)
            .putInt("botMoveTimeMs", s.botMoveTimeMs)
            .putInt("botBookMaxPly", s.botBookMaxPly)
            .putFloat("botHumanNoise", s.botHumanNoise)
            .putString("playerSide", s.playerSide)
            .putInt("engineThreads", s.engineThreads)
            .putInt("engineHashMb", s.engineHashMb)
            .putInt("analysisDepth", s.analysisDepth)
            .putInt("analysisMoveTimeMs", s.analysisMoveTimeMs)
            .putInt("analysisMultiPv", s.analysisMultiPv)
            .putBoolean("deterministicAnalysis", s.deterministicAnalysis)
            .putBoolean("computeThreats", s.computeThreats)
            .putInt("moveOverheadMs", s.moveOverheadMs)
            .putInt("slowMover", s.slowMover)
            .putBoolean("ponderEnabled", s.ponderEnabled)
            .putBoolean("showWdl", s.showWdl)
            .putString("syzygyPath", s.syzygyPath)
            .putInt("syzygyProbeDepth", s.syzygyProbeDepth)
            .putInt("syzygyProbeLimit", s.syzygyProbeLimit)
            .putString("customUciCommands", s.customUciCommands)
            .putString("boardTheme", s.boardTheme)
            .putBoolean("useExternalSkin", s.useExternalSkin)
            .putBoolean("skinPieceCropSquare", s.skinPieceCropSquare)
            .putString("coordLightHex", s.coordLightHex)
            .putString("coordDarkHex", s.coordDarkHex)
            .putString("highlightHex", s.highlightHex)
            .putString("backgroundUri", s.backgroundUri)
            .putFloat("backgroundDim", s.backgroundDim)
            .putLong("activeCoachId", s.activeCoachId)
            .putString("apiKey", s.apiKey)
            .putString("apiEndpoint", s.apiEndpoint)
            .putString("apiModel", s.apiModel)
            .apply()
    }
}

class DatabaseHelper(context: Context) : SQLiteOpenHelper(context, "catchess.db", null, 2) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE coaches (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                name TEXT NOT NULL,
                system_prompt TEXT NOT NULL,
                avatar_uri TEXT,
                is_default INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE phrase_cache (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                coach_id INTEGER NOT NULL,
                event_type TEXT NOT NULL,
                phase TEXT NOT NULL,
                eco_code TEXT NOT NULL DEFAULT '',
                text TEXT NOT NULL,
                created_at INTEGER NOT NULL,
                last_used_at INTEGER NOT NULL DEFAULT 0,
                UNIQUE(coach_id, text) ON CONFLICT IGNORE
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE games (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                created_at INTEGER NOT NULL,
                player_color TEXT NOT NULL,
                bot_elo INTEGER NOT NULL,
                coach_id INTEGER NOT NULL,
                coach_name TEXT NOT NULL,
                result TEXT NOT NULL,
                termination TEXT NOT NULL,
                opening_eco TEXT NOT NULL DEFAULT '',
                opening_name TEXT NOT NULL DEFAULT '',
                white_accuracy REAL NOT NULL DEFAULT 0,
                black_accuracy REAL NOT NULL DEFAULT 0,
                pgn TEXT NOT NULL DEFAULT '',
                moves_count INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE game_moves (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                game_id INTEGER NOT NULL,
                ply INTEGER NOT NULL,
                side TEXT NOT NULL,
                uci TEXT NOT NULL,
                san TEXT NOT NULL,
                fen_before TEXT NOT NULL,
                fen_after TEXT NOT NULL,
                eval_cp_before INTEGER NOT NULL,
                mate_before INTEGER,
                eval_cp_after INTEGER NOT NULL,
                mate_after INTEGER,
                win_prob_before REAL NOT NULL,
                win_prob_after REAL NOT NULL,
                accuracy REAL NOT NULL,
                move_class TEXT NOT NULL,
                best_move_uci TEXT NOT NULL DEFAULT '',
                best_move_san TEXT NOT NULL DEFAULT '',
                threat_move_uci TEXT NOT NULL DEFAULT '',
                threat_move_san TEXT NOT NULL DEFAULT '',
                opening_eco TEXT NOT NULL DEFAULT '',
                opening_name TEXT NOT NULL DEFAULT '',
                coach_text TEXT NOT NULL DEFAULT '',
                coach_source TEXT NOT NULL DEFAULT 'NONE',
                coach_id INTEGER NOT NULL DEFAULT 1,
                depth INTEGER NOT NULL DEFAULT 0,
                wdl TEXT NOT NULL DEFAULT '',
                pv2_diff_win REAL NOT NULL DEFAULT 0,
                see_sac INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX idx_moves_game ON game_moves(game_id, ply)")
        db.execSQL("CREATE INDEX idx_cache_lookup ON phrase_cache(coach_id, event_type, phase)")

        val catValues = ContentValues().apply {
            put("name", DefaultCoachData.CAT_NAME)
            put("system_prompt", DefaultCoachData.CAT_SYSTEM_PROMPT)
            putNull("avatar_uri")
            put("is_default", 1)
        }
        db.insert("coaches", null, catValues)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            runCatching { db.execSQL("ALTER TABLE game_moves ADD COLUMN wdl TEXT NOT NULL DEFAULT ''") }
            runCatching { db.execSQL("ALTER TABLE game_moves ADD COLUMN pv2_diff_win REAL NOT NULL DEFAULT 0") }
            runCatching { db.execSQL("ALTER TABLE game_moves ADD COLUMN see_sac INTEGER NOT NULL DEFAULT 0") }
        }
    }

    fun getAllCoaches(): List<CoachProfile> {
        val list = mutableListOf<CoachProfile>()
        readableDatabase.rawQuery("SELECT id, name, system_prompt, avatar_uri, is_default FROM coaches ORDER BY id ASC", null).use { c ->
            while (c.moveToNext()) {
                list.add(
                    CoachProfile(
                        id = c.getLong(0),
                        name = c.getString(1),
                        systemPrompt = c.getString(2),
                        avatarUri = if (c.isNull(3)) null else c.getString(3),
                        isDefault = c.getInt(4) == 1
                    )
                )
            }
        }
        return list
    }

    fun getCoachById(id: Long): CoachProfile =
        getAllCoaches().firstOrNull { it.id == id } ?: getAllCoaches().first()

    fun saveCoach(coach: CoachProfile): Long {
        val cv = ContentValues().apply {
            put("name", coach.name.ifBlank { "Тренер" })
            put("system_prompt", coach.systemPrompt)
            if (coach.avatarUri != null) put("avatar_uri", coach.avatarUri) else putNull("avatar_uri")
            put("is_default", if (coach.isDefault) 1 else 0)
        }
        return if (coach.id > 0L) {
            writableDatabase.update("coaches", cv, "id = ?", arrayOf(coach.id.toString()))
            coach.id
        } else {
            writableDatabase.insert("coaches", null, cv)
        }
    }

    fun deleteCoach(id: Long) {
        if (id == 1L) return
        writableDatabase.delete("coaches", "id = ?", arrayOf(id.toString()))
        writableDatabase.delete("phrase_cache", "coach_id = ?", arrayOf(id.toString()))
    }

    fun savePhraseToCache(coachId: Long, eventType: String, phase: String, ecoCode: String, text: String) {
        val clean = text.trim()
        if (clean.length < 4) return
        val cv = ContentValues().apply {
            put("coach_id", coachId)
            put("event_type", eventType)
            put("phase", phase)
            put("eco_code", ecoCode)
            put("text", clean)
            put("created_at", System.currentTimeMillis())
            put("last_used_at", System.currentTimeMillis())
        }
        writableDatabase.insertWithOnConflict("phrase_cache", null, cv, SQLiteDatabase.CONFLICT_IGNORE)
    }

    fun pickCachedPhrase(coachId: Long, eventType: String, phase: String, ecoCode: String, recentTexts: List<String>): String? {
        fun queryCandidates(where: String, args: Array<String>): List<Pair<Long, String>> {
            val res = mutableListOf<Pair<Long, String>>()
            readableDatabase.rawQuery(
                "SELECT id, text FROM phrase_cache WHERE $where ORDER BY last_used_at ASC, RANDOM() LIMIT 15",
                args
            ).use { c ->
                while (c.moveToNext()) res.add(c.getLong(0) to c.getString(1))
            }
            return res
        }

        val pools = mutableListOf<List<Pair<Long, String>>>()
        if (ecoCode.isNotBlank()) pools.add(queryCandidates("coach_id = ? AND eco_code = ?", arrayOf(coachId.toString(), ecoCode)))
        pools.add(queryCandidates("coach_id = ? AND event_type = ? AND phase = ?", arrayOf(coachId.toString(), eventType, phase)))
        pools.add(queryCandidates("coach_id = ? AND event_type = ?", arrayOf(coachId.toString(), eventType)))
        pools.add(queryCandidates("coach_id = ?", arrayOf(coachId.toString())))

        for (pool in pools) {
            if (pool.isEmpty()) continue
            val fresh = pool.firstOrNull { it.second !in recentTexts } ?: pool.first()
            val cv = ContentValues().apply { put("last_used_at", System.currentTimeMillis()) }
            writableDatabase.update("phrase_cache", cv, "id = ?", arrayOf(fresh.first.toString()))
            return fresh.second
        }
        return null
    }

    fun getCacheCount(coachId: Long? = null): Int {
        val sql = if (coachId != null) "SELECT COUNT(*) FROM phrase_cache WHERE coach_id = $coachId" else "SELECT COUNT(*) FROM phrase_cache"
        readableDatabase.rawQuery(sql, null).use { c -> return if (c.moveToFirst()) c.getInt(0) else 0 }
    }

    fun getAllCachedPhrases(coachId: Long? = null): List<CachedPhrase> {
        val list = mutableListOf<CachedPhrase>()
        val sql = if (coachId != null) {
            "SELECT id, coach_id, event_type, phase, eco_code, text, created_at, last_used_at FROM phrase_cache WHERE coach_id = ? ORDER BY created_at DESC LIMIT 300"
        } else {
            "SELECT id, coach_id, event_type, phase, eco_code, text, created_at, last_used_at FROM phrase_cache ORDER BY created_at DESC LIMIT 300"
        }
        val args = if (coachId != null) arrayOf(coachId.toString()) else null
        readableDatabase.rawQuery(sql, args).use { c ->
            while (c.moveToNext()) {
                list.add(
                    CachedPhrase(
                        id = c.getLong(0),
                        coachId = c.getLong(1),
                        eventType = c.getString(2),
                        phase = c.getString(3),
                        ecoCode = c.getString(4),
                        text = c.getString(5),
                        createdAt = c.getLong(6),
                        lastUsedAt = c.getLong(7)
                    )
                )
            }
        }
        return list
    }

    fun clearPhraseCache(coachId: Long? = null) {
        if (coachId != null) writableDatabase.delete("phrase_cache", "coach_id = ?", arrayOf(coachId.toString()))
        else writableDatabase.delete("phrase_cache", null, null)
    }

    fun exportCacheToJson(): String {
        val arr = JSONArray()
        getAllCachedPhrases().forEach { p ->
            arr.put(JSONObject().apply {
                put("coachId", p.coachId)
                put("eventType", p.eventType)
                put("phase", p.phase)
                put("ecoCode", p.ecoCode)
                put("text", p.text)
            })
        }
        return arr.toString(2)
    }

    fun importCacheFromJson(jsonText: String): Int {
        var imported = 0
        val arr = JSONArray(jsonText)
        for (i in 0 until arr.length()) {
            val obj = arr.getJSONObject(i)
            savePhraseToCache(
                coachId = obj.optLong("coachId", 1L),
                eventType = obj.optString("eventType", "good"),
                phase = obj.optString("phase", "middlegame"),
                ecoCode = obj.optString("ecoCode", ""),
                text = obj.optString("text", "")
            )
            imported++
        }
        return imported
    }

    fun createGame(game: GameRecord): Long {
        val cv = ContentValues().apply {
            put("created_at", game.createdAt)
            put("player_color", game.playerColor)
            put("bot_elo", game.botElo)
            put("coach_id", game.coachId)
            put("coach_name", game.coachName)
            put("result", game.result)
            put("termination", game.termination)
            put("opening_eco", game.openingEco)
            put("opening_name", game.openingName)
            put("white_accuracy", game.whiteAccuracy)
            put("black_accuracy", game.blackAccuracy)
            put("pgn", game.pgn)
            put("moves_count", game.movesCount)
        }
        return writableDatabase.insert("games", null, cv)
    }

    fun saveFullGame(game: GameRecord): Long {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val gameId = if (game.id > 0L) {
                val cv = ContentValues().apply {
                    put("result", game.result)
                    put("termination", game.termination)
                    put("opening_eco", game.openingEco)
                    put("opening_name", game.openingName)
                    put("white_accuracy", game.whiteAccuracy)
                    put("black_accuracy", game.blackAccuracy)
                    put("pgn", game.pgn)
                    put("moves_count", game.moves.size)
                }
                db.update("games", cv, "id = ?", arrayOf(game.id.toString()))
                game.id
            } else {
                createGame(game.copy(movesCount = game.moves.size))
            }

            db.delete("game_moves", "game_id = ?", arrayOf(gameId.toString()))
            for (m in game.moves) {
                val mcv = ContentValues().apply {
                    put("game_id", gameId)
                    put("ply", m.ply)
                    put("side", m.side)
                    put("uci", m.uci)
                    put("san", m.san)
                    put("fen_before", m.fenBefore)
                    put("fen_after", m.fenAfter)
                    put("eval_cp_before", m.evalCpBefore)
                    if (m.mateBefore != null) put("mate_before", m.mateBefore) else putNull("mate_before")
                    put("eval_cp_after", m.evalCpAfter)
                    if (m.mateAfter != null) put("mate_after", m.mateAfter) else putNull("mate_after")
                    put("win_prob_before", m.winProbBefore)
                    put("win_prob_after", m.winProbAfter)
                    put("accuracy", m.accuracy)
                    put("move_class", m.moveClass.code)
                    put("best_move_uci", m.bestMoveUci)
                    put("best_move_san", m.bestMoveSan)
                    put("threat_move_uci", m.threatMoveUci)
                    put("threat_move_san", m.threatMoveSan)
                    put("opening_eco", m.openingEco)
                    put("opening_name", m.openingName)
                    put("coach_text", m.coachText)
                    put("coach_source", m.coachSource)
                    put("coach_id", m.coachId)
                    put("depth", m.depth)
                    put("wdl", m.wdl)
                    put("pv2_diff_win", m.pv2DiffWin)
                    put("see_sac", m.seeSac)
                }
                db.insert("game_moves", null, mcv)
            }
            db.setTransactionSuccessful()
            return gameId
        } finally {
            db.endTransaction()
        }
    }

    fun getAllGamesSummary(): List<GameRecord> {
        val list = mutableListOf<GameRecord>()
        readableDatabase.rawQuery(
            """
            SELECT id, created_at, player_color, bot_elo, coach_id, coach_name,
                   result, termination, opening_eco, opening_name,
                   white_accuracy, black_accuracy, pgn, moves_count
            FROM games WHERE moves_count > 0 ORDER BY created_at DESC
            """.trimIndent(),
            null
        ).use { c ->
            while (c.moveToNext()) {
                list.add(
                    GameRecord(
                        id = c.getLong(0),
                        createdAt = c.getLong(1),
                        playerColor = c.getString(2),
                        botElo = c.getInt(3),
                        coachId = c.getLong(4),
                        coachName = c.getString(5),
                        result = c.getString(6),
                        termination = c.getString(7),
                        openingEco = c.getString(8),
                        openingName = c.getString(9),
                        whiteAccuracy = c.getDouble(10),
                        blackAccuracy = c.getDouble(11),
                        pgn = c.getString(12),
                        movesCount = c.getInt(13)
                    )
                )
            }
        }
        return list
    }

    fun getGameWithMoves(gameId: Long): GameRecord? {
        val summary = getAllGamesSummary().firstOrNull { it.id == gameId } ?: return null
        val moves = mutableListOf<MoveRecord>()
        readableDatabase.rawQuery(
            """
            SELECT id, game_id, ply, side, uci, san, fen_before, fen_after,
                   eval_cp_before, mate_before, eval_cp_after, mate_after,
                   win_prob_before, win_prob_after, accuracy, move_class,
                   best_move_uci, best_move_san, threat_move_uci, threat_move_san,
                   opening_eco, opening_name, coach_text, coach_source, coach_id, depth,
                   wdl, pv2_diff_win, see_sac
            FROM game_moves WHERE game_id = ? ORDER BY ply ASC
            """.trimIndent(),
            arrayOf(gameId.toString())
        ).use { c ->
            while (c.moveToNext()) {
                moves.add(
                    MoveRecord(
                        id = c.getLong(0),
                        gameId = c.getLong(1),
                        ply = c.getInt(2),
                        side = c.getString(3),
                        uci = c.getString(4),
                        san = c.getString(5),
                        fenBefore = c.getString(6),
                        fenAfter = c.getString(7),
                        evalCpBefore = c.getInt(8),
                        mateBefore = if (c.isNull(9)) null else c.getInt(9),
                        evalCpAfter = c.getInt(10),
                        mateAfter = if (c.isNull(11)) null else c.getInt(11),
                        winProbBefore = c.getDouble(12),
                        winProbAfter = c.getDouble(13),
                        accuracy = c.getDouble(14),
                        moveClass = MoveClass.fromCode(c.getString(15)),
                        bestMoveUci = c.getString(16),
                        bestMoveSan = c.getString(17),
                        threatMoveUci = c.getString(18),
                        threatMoveSan = c.getString(19),
                        openingEco = c.getString(20),
                        openingName = c.getString(21),
                        coachText = c.getString(22),
                        coachSource = c.getString(23),
                        coachId = c.getLong(24),
                        depth = c.getInt(25),
                        wdl = if (c.isNull(26)) "" else c.getString(26),
                        pv2DiffWin = if (c.isNull(27)) 0.0 else c.getDouble(27),
                        seeSac = if (c.isNull(28)) 0 else c.getInt(28)
                    )
                )
            }
        }
        return summary.copy(moves = moves)
    }

    fun deleteGame(gameId: Long) {
        writableDatabase.delete("game_moves", "game_id = ?", arrayOf(gameId.toString()))
        writableDatabase.delete("games", "id = ?", arrayOf(gameId.toString()))
    }

    fun exportGameToJson(game: GameRecord): String {
        val obj = JSONObject().apply {
            put("id", game.id)
            put("createdAt", game.createdAt)
            put("playerColor", game.playerColor)
            put("botElo", game.botElo)
            put("coachName", game.coachName)
            put("result", game.result)
            put("termination", game.termination)
            put("openingEco", game.openingEco)
            put("openingName", game.openingName)
            put("whiteAccuracy", game.whiteAccuracy)
            put("blackAccuracy", game.blackAccuracy)
            put("pgn", game.pgn)
            val arr = JSONArray()
            game.moves.forEach { m ->
                arr.put(JSONObject().apply {
                    put("ply", m.ply)
                    put("side", m.side)
                    put("san", m.san)
                    put("uci", m.uci)
                    put("moveClass", m.moveClass.code)
                    put("evalAfter", MoveAnalyzer.formatEval(m.evalCpAfter, m.mateAfter))
                    put("accuracy", m.accuracy)
                    put("depth", m.depth)
                    put("wdl", m.wdl)
                    put("pv2GapWin", m.pv2DiffWin)
                    put("seeSac", m.seeSac)
                    put("bestMove", m.bestMoveSan)
                    put("threat", m.threatMoveSan)
                    put("coachText", m.coachText)
                    put("coachSource", m.coachSource)
                })
            }
            put("moves", arr)
        }
        return obj.toString(2)
    }
}

package ru.chezok.catchess.core.data.db

import androidx.room.TypeConverter
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import ru.chezok.catchess.core.analytics.MoveClassification
import ru.chezok.catchess.core.analytics.ScoreType
import ru.chezok.catchess.core.chess.GamePhase
import ru.chezok.catchess.core.data.repository.CoachCacheSource
import ru.chezok.catchess.core.data.repository.CoachTone
import ru.chezok.catchess.core.data.repository.CoachVerbosity
import ru.chezok.catchess.core.data.repository.GameResult
import ru.chezok.catchess.core.data.repository.GameSource
import ru.chezok.catchess.core.data.repository.PlayerColor
import ru.chezok.catchess.core.data.repository.SkinSource

class CatChessTypeConverters {
    private val json = Json { ignoreUnknownKeys = true }
    private val stringListSerializer = ListSerializer(String.serializer())
    private val intMapSerializer = MapSerializer(String.serializer(), Int.serializer())

    @TypeConverter fun fromGameSource(value: GameSource): String = value.name
    @TypeConverter fun toGameSource(value: String): GameSource = GameSource.valueOf(value)

    @TypeConverter fun fromPlayerColor(value: PlayerColor): String = value.name
    @TypeConverter fun toPlayerColor(value: String): PlayerColor = PlayerColor.valueOf(value)

    @TypeConverter fun fromGameResult(value: GameResult): String = value.pgnToken
    @TypeConverter fun toGameResult(value: String): GameResult = GameResult.fromPgn(value)

    @TypeConverter fun fromGamePhase(value: GamePhase): String = value.name
    @TypeConverter fun toGamePhase(value: String): GamePhase = GamePhase.valueOf(value)

    @TypeConverter fun fromScoreType(value: ScoreType): String = value.name
    @TypeConverter fun toScoreType(value: String): ScoreType = ScoreType.valueOf(value)

    @TypeConverter fun fromClassification(value: MoveClassification): String = value.name
    @TypeConverter fun toClassification(value: String): MoveClassification = MoveClassification.valueOf(value)

    @TypeConverter fun fromCoachTone(value: CoachTone): String = value.name
    @TypeConverter fun toCoachTone(value: String): CoachTone = CoachTone.valueOf(value)

    @TypeConverter fun fromCoachVerbosity(value: CoachVerbosity): String = value.name
    @TypeConverter fun toCoachVerbosity(value: String): CoachVerbosity = CoachVerbosity.valueOf(value)

    @TypeConverter fun fromCoachCacheSource(value: CoachCacheSource): String = value.name
    @TypeConverter fun toCoachCacheSource(value: String): CoachCacheSource = CoachCacheSource.valueOf(value)

    @TypeConverter fun fromSkinSource(value: SkinSource): String = value.name
    @TypeConverter fun toSkinSource(value: String): SkinSource = SkinSource.valueOf(value)

    @TypeConverter fun fromStringList(value: List<String>?): String =
        if (value.isNullOrEmpty()) "[]" else json.encodeToString(stringListSerializer, value)

    @TypeConverter fun toStringList(value: String?): List<String> =
        if (value.isNullOrBlank()) emptyList() else runCatching {
            json.decodeFromString(stringListSerializer, value)
        }.getOrDefault(emptyList())

    @TypeConverter fun fromIntMap(value: Map<String, Int>?): String =
        if (value.isNullOrEmpty()) "{}" else json.encodeToString(intMapSerializer, value)

    @TypeConverter fun toIntMap(value: String?): Map<String, Int> =
        if (value.isNullOrBlank()) emptyMap() else runCatching {
            json.decodeFromString(intMapSerializer, value)
        }.getOrDefault(emptyMap())
}

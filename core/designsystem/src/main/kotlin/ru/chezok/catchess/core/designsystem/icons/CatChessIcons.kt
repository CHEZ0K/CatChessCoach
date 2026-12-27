package ru.chezok.catchess.core.designsystem.icons

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/**
 * Programmatic 24x24 Jetpack Compose [ImageVector] icon set for CatChessCoach.
 * Zero Unicode pictographs or emojis are used anywhere in the design system.
 */
object CatChessIcons {
    private val DefaultStroke = SolidColor(Color.White)

    private inline fun buildIcon(
        name: String,
        autoMirror: Boolean = false,
        block: ImageVector.Builder.() -> Unit,
    ): ImageVector = ImageVector.Builder(
        name = name,
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
        autoMirror = autoMirror,
    ).apply(block).build()

    private fun ImageVector.Builder.strokePath(
        strokeWidth: Float = 2f,
        cap: StrokeCap = StrokeCap.Round,
        join: StrokeJoin = StrokeJoin.Round,
        pathData: PathBuilder.() -> Unit,
    ) {
        path(
            fill = null,
            stroke = DefaultStroke,
            strokeLineWidth = strokeWidth,
            strokeLineCap = cap,
            strokeLineJoin = join,
            pathBuilder = pathData,
        )
    }

    private fun ImageVector.Builder.fillPath(
        fillType: PathFillType = PathFillType.NonZero,
        pathData: PathBuilder.() -> Unit,
    ) {
        path(
            fill = DefaultStroke,
            stroke = null,
            pathFillType = fillType,
            pathBuilder = pathData,
        )
    }

    val Play: ImageVector by lazy {
        buildIcon("CatChessPlay") {
            fillPath {
                moveTo(7f, 5.2f)
                lineTo(19f, 12f)
                lineTo(7f, 18.8f)
                close()
            }
        }
    }

    val Pause: ImageVector by lazy {
        buildIcon("CatChessPause") {
            fillPath {
                moveTo(6f, 5f); horizontalLineTo(10f); verticalLineTo(19f); horizontalLineTo(6f); close()
                moveTo(14f, 5f); horizontalLineTo(18f); verticalLineTo(19f); horizontalLineTo(14f); close()
            }
        }
    }

    val Review: ImageVector by lazy {
        buildIcon("CatChessReview") {
            strokePath {
                moveTo(4f, 19f)
                horizontalLineTo(20f)
                moveTo(6f, 15f)
                lineTo(10f, 10f)
                lineTo(14f, 13f)
                lineTo(19f, 6.5f)
            }
            strokePath(strokeWidth = 2f) {
                moveTo(15.5f, 6.5f)
                horizontalLineTo(19f)
                verticalLineTo(10f)
            }
        }
    }

    val Journal: ImageVector by lazy {
        buildIcon("CatChessJournal") {
            strokePath {
                moveTo(4f, 5.5f)
                curveTo(6.5f, 4.5f, 9.5f, 4.5f, 12f, 6f)
                curveTo(14.5f, 4.5f, 17.5f, 4.5f, 20f, 5.5f)
                verticalLineTo(18.5f)
                curveTo(17.5f, 17.5f, 14.5f, 17.5f, 12f, 19f)
                curveTo(9.5f, 17.5f, 6.5f, 17.5f, 4f, 18.5f)
                close()
                moveTo(12f, 6f)
                verticalLineTo(19f)
            }
        }
    }

    val Settings: ImageVector by lazy {
        buildIcon("CatChessSettings") {
            strokePath {
                moveTo(4f, 7f); horizontalLineTo(8f)
                moveTo(12f, 7f); horizontalLineTo(20f)
                moveTo(4f, 12f); horizontalLineTo(14f)
                moveTo(18f, 12f); horizontalLineTo(20f)
                moveTo(4f, 17f); horizontalLineTo(7f)
                moveTo(11f, 17f); horizontalLineTo(20f)
            }
            strokePath {
                moveTo(10f, 5f)
                curveTo(11.1f, 5f, 12f, 5.9f, 12f, 7f)
                curveTo(12f, 8.1f, 11.1f, 9f, 10f, 9f)
                curveTo(8.9f, 9f, 8f, 8.1f, 8f, 7f)
                curveTo(8f, 5.9f, 8.9f, 5f, 10f, 5f)
                close()
                moveTo(16f, 10f)
                curveTo(17.1f, 10f, 18f, 10.9f, 18f, 12f)
                curveTo(18f, 13.1f, 17.1f, 14f, 16f, 14f)
                curveTo(14.9f, 14f, 14f, 13.1f, 14f, 12f)
                curveTo(14f, 10.9f, 14.9f, 10f, 16f, 10f)
                close()
                moveTo(9f, 15f)
                curveTo(10.1f, 15f, 11f, 15.9f, 11f, 17f)
                curveTo(11f, 18.1f, 10.1f, 19f, 9f, 19f)
                curveTo(7.9f, 19f, 7f, 18.1f, 7f, 17f)
                curveTo(7f, 15.9f, 7.9f, 15f, 9f, 15f)
                close()
            }
        }
    }

    val FlipBoard: ImageVector by lazy {
        buildIcon("CatChessFlipBoard") {
            strokePath {
                moveTo(7f, 4f)
                verticalLineTo(19f)
                moveTo(4f, 7f)
                lineTo(7f, 4f)
                lineTo(10f, 7f)
                moveTo(17f, 20f)
                verticalLineTo(5f)
                moveTo(14f, 17f)
                lineTo(17f, 20f)
                lineTo(20f, 17f)
            }
        }
    }

    val First: ImageVector by lazy {
        buildIcon("CatChessFirst", autoMirror = true) {
            strokePath {
                moveTo(6f, 6f)
                verticalLineTo(18f)
                moveTo(17.5f, 6f)
                lineTo(11f, 12f)
                lineTo(17.5f, 18f)
            }
        }
    }

    val Prev: ImageVector by lazy {
        buildIcon("CatChessPrev", autoMirror = true) {
            strokePath {
                moveTo(15f, 6f)
                lineTo(9f, 12f)
                lineTo(15f, 18f)
            }
        }
    }

    val Next: ImageVector by lazy {
        buildIcon("CatChessNext", autoMirror = true) {
            strokePath {
                moveTo(9f, 6f)
                lineTo(15f, 12f)
                lineTo(9f, 18f)
            }
        }
    }

    val Last: ImageVector by lazy {
        buildIcon("CatChessLast", autoMirror = true) {
            strokePath {
                moveTo(18f, 6f)
                verticalLineTo(18f)
                moveTo(6.5f, 6f)
                lineTo(13f, 12f)
                lineTo(6.5f, 18f)
            }
        }
    }

    val Threat: ImageVector by lazy {
        buildIcon("CatChessThreat") {
            strokePath {
                moveTo(12f, 4f)
                lineTo(21f, 19.5f)
                horizontalLineTo(3f)
                close()
                moveTo(12f, 9.5f)
                verticalLineTo(14f)
            }
            fillPath {
                moveTo(12f, 16.2f)
                curveTo(12.65f, 16.2f, 13.1f, 16.65f, 13.1f, 17.2f)
                curveTo(13.1f, 17.8f, 12.65f, 18.2f, 12f, 18.2f)
                curveTo(11.35f, 18.2f, 10.9f, 17.8f, 10.9f, 17.2f)
                curveTo(10.9f, 16.65f, 11.35f, 16.2f, 12f, 16.2f)
                close()
            }
        }
    }

    val Palette: ImageVector by lazy {
        buildIcon("CatChessPalette") {
            strokePath {
                moveTo(12f, 3.5f)
                curveTo(7f, 3.5f, 3.5f, 7f, 3.5f, 12f)
                curveTo(3.5f, 16.8f, 7.2f, 20.5f, 12f, 20.5f)
                curveTo(13.4f, 20.5f, 14.3f, 19.6f, 14.3f, 18.4f)
                curveTo(14.3f, 17.8f, 14f, 17.3f, 13.7f, 16.8f)
                curveTo(13.3f, 16.1f, 13.8f, 15.2f, 14.6f, 15.2f)
                horizontalLineTo(16.6f)
                curveTo(19f, 15.2f, 20.5f, 13.4f, 20.5f, 11.3f)
                curveTo(20.5f, 6.8f, 16.9f, 3.5f, 12f, 3.5f)
                close()
            }
            fillPath {
                moveTo(8.5f, 10.5f); curveTo(9.1f, 10.5f, 9.6f, 10f, 9.6f, 9.4f); curveTo(9.6f, 8.8f, 9.1f, 8.3f, 8.5f, 8.3f); curveTo(7.9f, 8.3f, 7.4f, 8.8f, 7.4f, 9.4f); curveTo(7.4f, 10f, 7.9f, 10.5f, 8.5f, 10.5f); close()
                moveTo(12.2f, 8.6f); curveTo(12.8f, 8.6f, 13.3f, 8.1f, 13.3f, 7.5f); curveTo(13.3f, 6.9f, 12.8f, 6.4f, 12.2f, 6.4f); curveTo(11.6f, 6.4f, 11.1f, 6.9f, 11.1f, 7.5f); curveTo(11.1f, 8.1f, 11.6f, 8.6f, 12.2f, 8.6f); close()
                moveTo(16f, 10.6f); curveTo(16.6f, 10.6f, 17.1f, 10.1f, 17.1f, 9.5f); curveTo(17.1f, 8.9f, 16.6f, 8.4f, 16f, 8.4f); curveTo(15.4f, 8.4f, 14.9f, 8.9f, 14.9f, 9.5f); curveTo(14.9f, 10.1f, 15.4f, 10.6f, 16f, 10.6f); close()
                moveTo(8.5f, 14.8f); curveTo(9.1f, 14.8f, 9.6f, 14.3f, 9.6f, 13.7f); curveTo(9.6f, 13.1f, 9.1f, 12.6f, 8.5f, 12.6f); curveTo(7.9f, 12.6f, 7.4f, 13.1f, 7.4f, 13.7f); curveTo(7.4f, 14.3f, 7.9f, 14.8f, 8.5f, 14.8f); close()
            }
        }
    }

    val Coach: ImageVector by lazy {
        buildIcon("CatChessCoach") {
            strokePath {
                moveTo(9.5f, 5f)
                curveTo(7.5f, 5f, 6f, 6.5f, 6f, 8.5f)
                curveTo(4.7f, 9.2f, 4f, 10.6f, 4.2f, 12.1f)
                curveTo(3.8f, 13.5f, 4.4f, 15.1f, 5.7f, 15.9f)
                curveTo(6.1f, 17.7f, 7.6f, 19f, 9.5f, 19f)
                horizontalLineTo(12f)
                verticalLineTo(5f)
                close()
                moveTo(14.5f, 5f)
                curveTo(16.5f, 5f, 18f, 6.5f, 18f, 8.5f)
                curveTo(19.3f, 9.2f, 20f, 10.6f, 19.8f, 12.1f)
                curveTo(20.2f, 13.5f, 19.6f, 15.1f, 18.3f, 15.9f)
                curveTo(17.9f, 17.7f, 16.4f, 19f, 14.5f, 19f)
                horizontalLineTo(12f)
                verticalLineTo(5f)
                close()
                moveTo(8.5f, 10.5f); horizontalLineTo(12f)
                moveTo(12f, 13.5f); horizontalLineTo(15.5f)
            }
        }
    }

    val Import: ImageVector by lazy {
        buildIcon("CatChessImport") {
            strokePath {
                moveTo(12f, 4f)
                verticalLineTo(15f)
                moveTo(8f, 11f)
                lineTo(12f, 15f)
                lineTo(16f, 11f)
                moveTo(5f, 16f)
                verticalLineTo(19f)
                horizontalLineTo(19f)
                verticalLineTo(16f)
            }
        }
    }

    val Export: ImageVector by lazy {
        buildIcon("CatChessExport") {
            strokePath {
                moveTo(12f, 15f)
                verticalLineTo(4f)
                moveTo(8f, 8f)
                lineTo(12f, 4f)
                lineTo(16f, 8f)
                moveTo(5f, 16f)
                verticalLineTo(19f)
                horizontalLineTo(19f)
                verticalLineTo(16f)
            }
        }
    }

    val Search: ImageVector by lazy {
        buildIcon("CatChessSearch") {
            strokePath {
                moveTo(11f, 4.5f)
                curveTo(14.59f, 4.5f, 17.5f, 7.41f, 17.5f, 11f)
                curveTo(17.5f, 14.59f, 14.59f, 17.5f, 11f, 17.5f)
                curveTo(7.41f, 17.5f, 4.5f, 14.59f, 4.5f, 11f)
                curveTo(4.5f, 7.41f, 7.41f, 4.5f, 11f, 4.5f)
                close()
                moveTo(16f, 16f)
                lineTo(20f, 20f)
            }
        }
    }

    val Star: ImageVector by lazy {
        buildIcon("CatChessStar") {
            strokePath(strokeWidth = 1.9f) {
                moveTo(12f, 3.8f)
                lineTo(14.55f, 8.96f)
                lineTo(20.25f, 9.79f)
                lineTo(16.12f, 13.81f)
                lineTo(17.1f, 19.48f)
                lineTo(12f, 16.8f)
                lineTo(6.9f, 19.48f)
                lineTo(7.88f, 13.81f)
                lineTo(3.75f, 9.79f)
                lineTo(9.45f, 8.96f)
                close()
            }
        }
    }

    val StarFilled: ImageVector by lazy {
        buildIcon("CatChessStarFilled") {
            fillPath {
                moveTo(12f, 3.5f)
                lineTo(14.65f, 8.87f)
                lineTo(20.58f, 9.73f)
                lineTo(16.29f, 13.91f)
                lineTo(17.3f, 19.81f)
                lineTo(12f, 17.02f)
                lineTo(6.7f, 19.81f)
                lineTo(7.71f, 13.91f)
                lineTo(3.42f, 9.73f)
                lineTo(9.35f, 8.87f)
                close()
            }
        }
    }

    val Trash: ImageVector by lazy {
        buildIcon("CatChessTrash") {
            strokePath {
                moveTo(4.5f, 7f)
                horizontalLineTo(19.5f)
                moveTo(9f, 7f)
                verticalLineTo(4.5f)
                horizontalLineTo(15f)
                verticalLineTo(7f)
                moveTo(6.5f, 7f)
                lineTo(7.5f, 19.5f)
                horizontalLineTo(16.5f)
                lineTo(17.5f, 7f)
                moveTo(10f, 11f)
                verticalLineTo(16f)
                moveTo(14f, 11f)
                verticalLineTo(16f)
            }
        }
    }

    val Close: ImageVector by lazy {
        buildIcon("CatChessClose") {
            strokePath {
                moveTo(6f, 6f)
                lineTo(18f, 18f)
                moveTo(18f, 6f)
                lineTo(6f, 18f)
            }
        }
    }

    val Check: ImageVector by lazy {
        buildIcon("CatChessCheck") {
            strokePath(strokeWidth = 2.2f) {
                moveTo(5f, 12.5f)
                lineTo(10f, 17.5f)
                lineTo(19f, 7f)
            }
        }
    }

    val Copy: ImageVector by lazy {
        buildIcon("CatChessCopy") {
            strokePath {
                moveTo(9f, 9f)
                horizontalLineTo(19f)
                verticalLineTo(19f)
                horizontalLineTo(9f)
                close()
                moveTo(5f, 15f)
                horizontalLineTo(4.5f)
                verticalLineTo(5f)
                horizontalLineTo(14.5f)
                verticalLineTo(5.5f)
            }
        }
    }

    val Back: ImageVector by lazy {
        buildIcon("CatChessBack", autoMirror = true) {
            strokePath {
                moveTo(19f, 12f)
                horizontalLineTo(5.5f)
                moveTo(11f, 6.5f)
                lineTo(5.5f, 12f)
                lineTo(11f, 17.5f)
            }
        }
    }

    val VolumeOn: ImageVector by lazy {
        buildIcon("CatChessVolumeOn") {
            strokePath {
                moveTo(4f, 9.5f)
                horizontalLineTo(7.5f)
                lineTo(12f, 5.5f)
                verticalLineTo(18.5f)
                lineTo(7.5f, 14.5f)
                horizontalLineTo(4f)
                close()
                moveTo(15.5f, 9f)
                curveTo(16.7f, 10.1f, 16.7f, 13.9f, 15.5f, 15f)
                moveTo(18.2f, 6.5f)
                curveTo(20.6f, 8.9f, 20.6f, 15.1f, 18.2f, 17.5f)
            }
        }
    }

    val VolumeOff: ImageVector by lazy {
        buildIcon("CatChessVolumeOff") {
            strokePath {
                moveTo(4f, 9.5f)
                horizontalLineTo(7.5f)
                lineTo(12f, 5.5f)
                verticalLineTo(18.5f)
                lineTo(7.5f, 14.5f)
                horizontalLineTo(4f)
                close()
                moveTo(15.5f, 9.5f)
                lineTo(20.5f, 14.5f)
                moveTo(20.5f, 9.5f)
                lineTo(15.5f, 14.5f)
            }
        }
    }

    val Hint: ImageVector by lazy {
        buildIcon("CatChessHint") {
            strokePath {
                moveTo(9f, 17.5f); horizontalLineTo(15f)
                moveTo(10f, 20.2f); horizontalLineTo(14f)
                moveTo(9f, 14.8f)
                curveTo(7.2f, 13.6f, 6.2f, 11.7f, 6.5f, 9.5f)
                curveTo(6.9f, 6.6f, 9.3f, 4.3f, 12.2f, 4.5f)
                curveTo(15.2f, 4.6f, 17.5f, 7f, 17.5f, 10f)
                curveTo(17.5f, 12f, 16.5f, 13.8f, 15f, 14.8f)
                verticalLineTo(17.5f)
                horizontalLineTo(9f)
                close()
            }
        }
    }

    val Undo: ImageVector by lazy {
        buildIcon("CatChessUndo", autoMirror = true) {
            strokePath {
                moveTo(8f, 7f)
                lineTo(4f, 11f)
                lineTo(8f, 15f)
                moveTo(4f, 11f)
                horizontalLineTo(14.5f)
                curveTo(17.5f, 11f, 20f, 13.3f, 20f, 16.2f)
                curveTo(20f, 17.2f, 19.6f, 18.2f, 19f, 19f)
            }
        }
    }

    val Resign: ImageVector by lazy {
        buildIcon("CatChessResign") {
            strokePath {
                moveTo(6f, 4f)
                verticalLineTo(20f)
                moveTo(6f, 5f)
                horizontalLineTo(18f)
                lineTo(15.5f, 9.5f)
                lineTo(18f, 14f)
                horizontalLineTo(6f)
            }
        }
    }

    val Branch: ImageVector by lazy {
        buildIcon("CatChessBranch") {
            strokePath {
                moveTo(7f, 5f); verticalLineTo(19f)
                moveTo(17f, 8f); curveTo(17f, 12f, 7f, 10f, 7f, 15f)
            }
            strokePath {
                moveTo(7f, 3.2f)
                curveTo(8f, 3.2f, 8.8f, 4f, 8.8f, 5f)
                curveTo(8.8f, 6f, 8f, 6.8f, 7f, 6.8f)
                curveTo(6f, 6.8f, 5.2f, 6f, 5.2f, 5f)
                curveTo(5.2f, 4f, 6f, 3.2f, 7f, 3.2f)
                close()
                moveTo(17f, 4.4f)
                curveTo(18f, 4.4f, 18.8f, 5.2f, 18.8f, 6.2f)
                curveTo(18.8f, 7.2f, 18f, 8f, 17f, 8f)
                curveTo(16f, 8f, 15.2f, 7.2f, 15.2f, 6.2f)
                curveTo(15.2f, 5.2f, 16f, 4.4f, 17f, 4.4f)
                close()
                moveTo(7f, 17.2f)
                curveTo(8f, 17.2f, 8.8f, 18f, 8.8f, 19f)
                curveTo(8.8f, 20f, 8f, 20.8f, 7f, 20.8f)
                curveTo(6f, 20.8f, 5.2f, 20f, 5.2f, 19f)
                curveTo(5.2f, 18f, 6f, 17.2f, 7f, 17.2f)
                close()
            }
        }
    }

    val More: ImageVector by lazy {
        buildIcon("CatChessMore") {
            fillPath {
                moveTo(6f, 10.2f); curveTo(7f, 10.2f, 7.8f, 11f, 7.8f, 12f); curveTo(7.8f, 13f, 7f, 13.8f, 6f, 13.8f); curveTo(5f, 13.8f, 4.2f, 13f, 4.2f, 12f); curveTo(4.2f, 11f, 5f, 10.2f, 6f, 10.2f); close()
                moveTo(12f, 10.2f); curveTo(13f, 10.2f, 13.8f, 11f, 13.8f, 12f); curveTo(13.8f, 13f, 13f, 13.8f, 12f, 13.8f); curveTo(11f, 13.8f, 10.2f, 13f, 10.2f, 12f); curveTo(10.2f, 11f, 11f, 10.2f, 12f, 10.2f); close()
                moveTo(18f, 10.2f); curveTo(19f, 10.2f, 19.8f, 11f, 19.8f, 12f); curveTo(19.8f, 13f, 19f, 13.8f, 18f, 13.8f); curveTo(17f, 13.8f, 16.2f, 13f, 16.2f, 12f); curveTo(16.2f, 11f, 17f, 10.2f, 18f, 10.2f); close()
            }
        }
    }

    val Cpu: ImageVector by lazy {
        buildIcon("CatChessCpu") {
            strokePath {
                moveTo(7f, 7f); horizontalLineTo(17f); verticalLineTo(17f); horizontalLineTo(7f); close()
                moveTo(10f, 10f); horizontalLineTo(14f); verticalLineTo(14f); horizontalLineTo(10f); close()
                moveTo(9.5f, 4f); verticalLineTo(7f)
                moveTo(14.5f, 4f); verticalLineTo(7f)
                moveTo(9.5f, 17f); verticalLineTo(20f)
                moveTo(14.5f, 17f); verticalLineTo(20f)
                moveTo(4f, 9.5f); horizontalLineTo(7f)
                moveTo(4f, 14.5f); horizontalLineTo(7f)
                moveTo(17f, 9.5f); horizontalLineTo(20f)
                moveTo(17f, 14.5f); horizontalLineTo(20f)
            }
        }
    }

    val Shield: ImageVector by lazy {
        buildIcon("CatChessShield") {
            strokePath {
                moveTo(12f, 3.5f)
                lineTo(19f, 6.5f)
                verticalLineTo(11.8f)
                curveTo(19f, 16f, 16f, 19.2f, 12f, 20.5f)
                curveTo(8f, 19.2f, 5f, 16f, 5f, 11.8f)
                verticalLineTo(6.5f)
                close()
            }
        }
    }
}

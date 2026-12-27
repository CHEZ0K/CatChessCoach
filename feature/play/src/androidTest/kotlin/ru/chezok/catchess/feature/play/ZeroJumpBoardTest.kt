package ru.chezok.catchess.feature.play

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import kotlinx.collections.immutable.persistentListOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import ru.chezok.catchess.core.chess.Position
import ru.chezok.catchess.core.designsystem.board.BoardUiState
import ru.chezok.catchess.core.designsystem.board.PromotionState
import ru.chezok.catchess.core.designsystem.components.CoachToneMood
import ru.chezok.catchess.core.designsystem.theme.CatChessTheme

/**
 * Verifies the Zero-Jump Board invariant (strict 0f px tolerance on boundsInRoot)
 * across every dynamic mutation that occurs during live play.
 */
class ZeroJumpBoardTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun playBoard_neverShifts_acrossAllDynamicMutations_compactAndTall() {
        verifyMutationsForViewport(widthDp = 360, heightDp = 640)
    }

    @Test
    fun playBoard_neverShifts_acrossAllDynamicMutations_tallPhone() {
        verifyMutationsForViewport(widthDp = 412, heightDp = 915)
    }

    private fun verifyMutationsForViewport(widthDp: Int, heightDp: Int) {
        val baseBoard = BoardUiState.fromPosition(Position.startPosition())
        val stateHolder = mutableStateOf(
            PlayUiState(
                board = baseBoard,
                openingText = "",
                coach = CoachBannerUi(mood = CoachToneMood.IDLE, message = ""),
                multiPvLines = persistentListOf(),
            ),
        )

        composeRule.setContent {
            CatChessTheme {
                Box(modifier = Modifier.size(width = widthDp.dp, height = heightDp.dp)) {
                    PlayScreen(
                        state = stateHolder.value,
                        pieceRendererCache = null,
                        isLandscapeOverride = false,
                    )
                }
            }
        }

        val baseline = readBoardBounds()
        assertTrue("Board width must be positive", baseline.width > 0f)
        assertTrue("Board height must be positive", baseline.height > 0f)
        assertEquals("Board must be square", baseline.width, baseline.height, 0f)
        assertEquals("Board side must be a multiple of 8 px", 0f, baseline.width % 8f, 0f)

        // 1. Coach text: empty -> 1 word -> 500 words
        composeRule.runOnIdle {
            stateHolder.value = stateHolder.value.copy(
                coach = CoachBannerUi(mood = CoachToneMood.HAPPY, message = "Точно."),
            )
        }
        assertExactBounds("1-word coach text", baseline, readBoardBounds())

        val fiveHundredWords = buildFiveHundredWords()
        composeRule.runOnIdle {
            stateHolder.value = stateHolder.value.copy(
                coach = CoachBannerUi(mood = CoachToneMood.WARNING, message = fiveHundredWords),
            )
        }
        assertExactBounds("500-word coach text", baseline, readBoardBounds())

        // 2. Threat banner show -> hide
        composeRule.runOnIdle {
            stateHolder.value = stateHolder.value.copy(
                coach = stateHolder.value.coach.copy(
                    mood = CoachToneMood.ALERT,
                    threatBanner = ThreatBannerUi(label = "Угроза мата", targetSquare = "f7"),
                ),
            )
        }
        assertExactBounds("Threat banner visible", baseline, readBoardBounds())

        composeRule.runOnIdle {
            stateHolder.value = stateHolder.value.copy(
                coach = stateHolder.value.coach.copy(threatBanner = null),
            )
        }
        assertExactBounds("Threat banner hidden", baseline, readBoardBounds())

        // 3. Long opening line (single-line ellipsis)
        composeRule.runOnIdle {
            stateHolder.value = stateHolder.value.copy(
                openingText = "C65 Испанская партия, Берлинская защита, эндшпильный вариант Рио-де-Жанейро с отклонением и длинным комментарием",
            )
        }
        assertExactBounds("Long opening line", baseline, readBoardBounds())

        // 4. MultiPV 3 lines appear -> change -> clear
        val threePvLines = persistentListOf(
            MultiPvLineUi(1, "+0.48", 22, "d4 exd4 cxd4 Bb6", 0),
            MultiPvLineUi(2, "+0.31", 22, "c3 Bb6 d4 Bg4", 17),
            MultiPvLineUi(3, "+0.19", 21, "a3 Bxc3 Bxc3", 29),
        )
        composeRule.runOnIdle {
            stateHolder.value = stateHolder.value.copy(multiPvLines = threePvLines)
        }
        assertExactBounds("3 MultiPV lines", baseline, readBoardBounds())

        composeRule.runOnIdle {
            stateHolder.value = stateHolder.value.copy(multiPvLines = persistentListOf())
        }
        assertExactBounds("MultiPV cleared", baseline, readBoardBounds())

        // 5. PromotionOverlay open -> close
        composeRule.runOnIdle {
            stateHolder.value = stateHolder.value.copy(
                board = stateHolder.value.board.copy(
                    promotion = PromotionState(file = 4, isWhite = true, targetSquare = 60, fromSquare = 52),
                ),
            )
        }
        assertExactBounds("PromotionOverlay shown", baseline, readBoardBounds())

        composeRule.runOnIdle {
            stateHolder.value = stateHolder.value.copy(
                board = stateHolder.value.board.copy(promotion = null),
            )
        }
        assertExactBounds("PromotionOverlay hidden", baseline, readBoardBounds())
    }

    private fun readBoardBounds(): Rect {
        composeRule.onNodeWithTag(ZeroJumpTestTags.BoardSlot).assertIsDisplayed()
        return composeRule.onNodeWithTag(ZeroJumpTestTags.BoardSlot)
            .fetchSemanticsNode()
            .boundsInRoot
    }

    private fun assertExactBounds(scenario: String, expected: Rect, actual: Rect) {
        assertEquals("$scenario: left shifted", expected.left, actual.left, 0f)
        assertEquals("$scenario: top shifted", expected.top, actual.top, 0f)
        assertEquals("$scenario: right shifted", expected.right, actual.right, 0f)
        assertEquals("$scenario: bottom shifted", expected.bottom, actual.bottom, 0f)
    }

    private fun buildFiveHundredWords(): String {
        val base = listOf(
            "Контроль", "центра", "позволяет", "фигурам", "работать",
            "слаженно", "и", "подготовить", "прорыв", "на",
            "королевском", "фланге", "после", "хода", "d4",
            "или", "перевода", "ладьи", "на", "линию",
        )
        return List(500) { i -> base[i % base.size] }.joinToString(" ")
    }
}

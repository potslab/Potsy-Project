package com.potslab.potsy

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * P1-2 / edge-to-edge: при `enableEdgeToEdge` нижний док и подсказка над ним не должны
 * уходить под системную навигационную панель, а нижние отступы контента должны учитывать
 * её высоту. Гейт по исходнику SpatialShell — единственное место, где собирается оболочка.
 */
class EdgeToEdgeDockGateTest {

    private val source: String by lazy { File("src/main/java/com/potslab/potsy/SpatialShell.kt").readText() }

    @Test
    fun dockIsLiftedAboveNavigationBar() {
        val dockCall = source.substringAfter("MorphingCommandDock(").substringBefore("\n            )")
        assertTrue("док не найден в SpatialShell", dockCall.contains("onExpandedChange"))
        assertTrue(
            "MorphingCommandDock должен иметь navigationBarsPadding() в modifier",
            dockCall.contains(".align(Alignment.BottomCenter).navigationBarsPadding()"),
        )
    }

    @Test
    fun voiceDockNoticeIsLiftedAboveNavigationBar() {
        val noticeBlock = source.substringAfter("voiceDockNotice(coreState, currentSpace)?.let").substringBefore("AnimatedVisibility")
        assertTrue("блок voiceDockNotice не найден", noticeBlock.contains("dockHeight + dimens.md"))
        assertTrue(noticeBlock.contains(".navigationBarsPadding()"))
    }

    @Test
    fun contentBottomPaddingsIncludeNavigationInset() {
        val lines = source.lines().filter { it.contains("dockClearance") && it.contains("bottom =") }
        assertTrue("нижние contentPadding не найдены", lines.size >= 4)
        assertTrue(
            "нижние отступы контента должны добавлять navBottom: $lines",
            lines.all { it.contains("dockClearance + navBottom") },
        )
    }

    @Test
    fun coreContentPaddingPassedWithNavigationInset() {
        val coreCall = source.substringAfter("CoreAgentScreen(").substringBefore("PotsySpace.STICKERS")
        assertTrue(
            "CoreAgentScreen должен получать contentPadding с navBottom",
            coreCall.contains("bottom = dimens.dockClearance + navBottom"),
        )
    }
}

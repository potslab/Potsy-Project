package com.potslab.potsy

import com.google.common.truth.Truth.assertThat
import com.potslab.potsy.core.model.PotsySpace
import com.potslab.potsy.feature.coreagent.CoreAgentUiState
import org.junit.Test

class SpatialShellVoiceNoticeTest {

    @Test
    fun permissionNoticeVisibleInEverySpaceExceptCore() {
        val notice = "Доступ к микрофону получен — удерживайте кнопку микрофона"
        val state = CoreAgentUiState(voiceDockNotice = notice)

        // В Core текст рисует сам экран, в остальных пространствах — подсказка над доком.
        assertThat(voiceDockNotice(state, PotsySpace.CORE)).isNull()
        listOf(PotsySpace.PULSE, PotsySpace.STICKERS, PotsySpace.VAULT, PotsySpace.LINK).forEach { space ->
            assertThat(voiceDockNotice(state, space)).isEqualTo(notice)
        }
    }

    @Test
    fun noNoticeWithoutPermissionFeedback() {
        val state = CoreAgentUiState()
        PotsySpace.entries.forEach { space -> assertThat(voiceDockNotice(state, space)).isNull() }
    }
}

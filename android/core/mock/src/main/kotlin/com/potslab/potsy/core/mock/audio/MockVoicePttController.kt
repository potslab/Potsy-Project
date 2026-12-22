package com.potslab.potsy.core.mock.audio

import com.potslab.potsy.core.contracts.VoicePttController
import com.potslab.potsy.core.model.AudioLevel
import com.potslab.potsy.core.model.PttState
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Demo-заглушка контракта `VoicePttController`: в demo PTT остаётся mock-поведением
 * `CoreAgentViewModel` (контроллер в оболочке не используется).
 */
class MockVoicePttController @Inject constructor() : VoicePttController {
    private val _state = MutableStateFlow(PttState())
    private val _levels = MutableStateFlow(AudioLevel.Silent)

    override val state: StateFlow<PttState> = _state.asStateFlow()

    override val levels: StateFlow<AudioLevel> = _levels.asStateFlow()

    override fun press() = Unit

    override fun release() = Unit

    override fun cancel() = Unit
}

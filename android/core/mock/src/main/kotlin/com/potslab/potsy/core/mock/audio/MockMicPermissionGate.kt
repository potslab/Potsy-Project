package com.potslab.potsy.core.mock.audio

import com.potslab.potsy.core.contracts.MicPermissionGate
import javax.inject.Inject

/** Demo: разрешение на микрофон не требуется, PTT и захват работают на mock-поведении. */
class MockMicPermissionGate @Inject constructor() : MicPermissionGate {
    override fun hasRecordAudioPermission(): Boolean = true
}

package com.potslab.potsy.core.designsystem.components

import android.os.Build
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalView

/**
 * Тактильная отдача (docs/02 §5, ORIGINAL_BRIEF §2.3): смена состояния аватара,
 * подтверждение стикера, свайп пространства, удержание PTT. Использует
 * системные `HapticFeedbackConstants` через [View.performHapticFeedback] —
 * не требует разрешения VIBRATE и уважает системную настройку тактильности.
 */
class PotsyHaptics internal constructor(private val view: View?) {

    /** Смена состояния аватара. */
    fun stateChange() = perform(HapticFeedbackConstants.LONG_PRESS)

    /** Подтверждение стикера / принятие действия. */
    fun stickerConfirmed() =
        perform(
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) HapticFeedbackConstants.CONFIRM
            else HapticFeedbackConstants.VIRTUAL_KEY
        )

    /** Свайп между пространствами Spatial Deck. */
    fun spaceSwipe() =
        perform(
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) HapticFeedbackConstants.GESTURE_END
            else HapticFeedbackConstants.VIRTUAL_KEY
        )

    /** Начало удержания PTT. */
    fun pttPressed() = perform(HapticFeedbackConstants.CLOCK_TICK)

    /** Отпускание PTT. */
    fun pttReleased() = perform(HapticFeedbackConstants.VIRTUAL_KEY)

    /** Короткий тап по элементу. */
    fun tap() = perform(HapticFeedbackConstants.VIRTUAL_KEY)

    /** Открытие/закрытие веера дока. */
    fun expand() =
        perform(
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) HapticFeedbackConstants.GESTURE_END
            else HapticFeedbackConstants.KEYBOARD_TAP
        )

    private fun perform(constant: Int) {
        view?.performHapticFeedback(constant)
    }
}

@Composable
fun rememberPotsyHaptics(): PotsyHaptics {
    val view = LocalView.current
    return remember(view) { PotsyHaptics(view) }
}

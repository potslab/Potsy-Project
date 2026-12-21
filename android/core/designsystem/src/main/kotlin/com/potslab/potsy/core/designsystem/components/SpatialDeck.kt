package com.potslab.potsy.core.designsystem.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import com.potslab.potsy.core.designsystem.avatar.MiniParticleAvatar
import com.potslab.potsy.core.designsystem.avatar.ParticleBudget
import com.potslab.potsy.core.designsystem.avatar.PotsyParticleAvatar
import com.potslab.potsy.core.designsystem.theme.LocalPotsyColors
import com.potslab.potsy.core.designsystem.theme.PotsyColors
import com.potslab.potsy.core.designsystem.theme.isSystemReducedMotion
import com.potslab.potsy.core.model.AudioLevel
import com.potslab.potsy.core.model.AvatarState
import com.potslab.potsy.core.model.PotsySpace
import kotlin.math.abs
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest

/** Контекст страницы Spatial Deck: смещение относительно текущей страницы и пространство. */
@Stable
class SpatialDeckScope(
    val space: PotsySpace,
    val pageOffset: Float,
) {
    val isCurrent: Boolean get() = abs(pageOffset) < 0.02f

    /** Параллакс контента: смещение в долях ширины (0 на текущей странице). */
    val parallax: Float get() = -pageOffset * 0.3f
}

/**
 * Акцент фона с морфингом между текущей страницей и соседней по смещению
 * `currentPageOffsetFraction` ∈ [−0.5, 0.5]: на остановленной странице — ровно
 * акцент пространства, на середине свайпа — смесь двух соседей.
 */
internal fun blendedSpaceAccent(
    spaces: List<PotsySpace>,
    colors: PotsyColors,
    page: Int,
    offsetFraction: Float,
): Color {
    val current = spaces.getOrNull(page)?.let(colors::spaceAccent) ?: return colors.neonCyan
    val neighborIndex = if (offsetFraction > 0f) page + 1 else page - 1
    val neighbor = spaces.getOrNull(neighborIndex)?.let(colors::spaceAccent) ?: return current
    val blend = abs(offsetFraction).coerceIn(0f, 0.5f)
    return lerp(current, neighbor, blend)
}

/**
 * Spatial Deck (docs/02 §6): горизонтальный свайп между 5 пространствами
 * `PULSE → CORE → STICKERS → VAULT → LINK`.
 * - Кастомная трансформация страниц: `rotationY = ±8°·offset`,
 *   `scale = 1 − 0.06·|offset|`, `cameraDistance`, затухание на краях.
 * - Параллакс и морфинг фона (PotsyBackground с [spaceProgress] и акцентом).
 * - Shared-element перелёт аватара: hero в центре CORE → мини-орбита в шапке
 *   на остальных пространствах.
 * - Смена пространства — `onSpaceChange` + haptics при остановке на странице.
 */
@Composable
fun SpatialDeck(
    currentSpace: PotsySpace,
    onSpaceChange: (PotsySpace) -> Unit,
    modifier: Modifier = Modifier,
    spaces: List<PotsySpace> = PotsySpace.entries,
    avatarState: AvatarState = AvatarState.IDLE,
    levels: Flow<AudioLevel>? = null,
    simulateAudio: Boolean = false,
    reducedMotion: Boolean = isSystemReducedMotion(),
    showAvatar: Boolean = true,
    avatarParticleCount: Int = ParticleBudget.auto(),
    haptics: PotsyHaptics = rememberPotsyHaptics(),
    content: @Composable SpatialDeckScope.() -> Unit,
) {
    if (spaces.isEmpty()) return
    val colors = LocalPotsyColors.current
    val safeSpaces = remember(spaces) { spaces }
    val initialIndex = remember { safeSpaces.indexOf(currentSpace).coerceAtLeast(0) }
    val pagerState =
        rememberPagerState(
            initialPage = initialIndex,
            pageCount = { safeSpaces.size },
        )
    val latestSpace by rememberUpdatedState(currentSpace)
    val latestOnSpaceChange by rememberUpdatedState(onSpaceChange)
    val latestHaptics by rememberUpdatedState(haptics)

    // Свайп пользователя: страница остановилась → сообщаем наружу + haptic.
    LaunchedEffect(pagerState, safeSpaces) {
        snapshotFlow { pagerState.settledPage }.collectLatest { page ->
            val space = safeSpaces.getOrNull(page) ?: return@collectLatest
            if (space != latestSpace) {
                latestHaptics.spaceSwipe()
                latestOnSpaceChange(space)
            }
        }
    }

    // Программная смена пространства (док/чипы) → анимированный перелёт страницы.
    LaunchedEffect(currentSpace, safeSpaces) {
        val index = safeSpaces.indexOf(currentSpace)
        if (index >= 0 && pagerState.settledPage != index) {
            pagerState.animateScrollToPage(index)
        }
    }

    val pageOffsetFraction = pagerState.currentPageOffsetFraction
    val backgroundAccent =
        blendedSpaceAccent(
            spaces = safeSpaces,
            colors = colors,
            page = pagerState.currentPage,
            offsetFraction = pageOffsetFraction,
        )
    val coreIndex = safeSpaces.indexOf(PotsySpace.CORE).coerceAtLeast(0)
    val coreOffset =
        ((pagerState.currentPage - coreIndex) + pageOffsetFraction).coerceIn(-1f, 1f)

    BoxWithConstraints(modifier.fillMaxSize()) {
        val localDensity = LocalDensity.current
        val maxW = maxWidth
        val maxH = maxHeight
        val heroSize = min(maxW * 0.74f, 280.dp)
        val miniSize = 56.dp
        // HUD внутри сам держит statusBars inset — мини-аватар стартует под ним.
        val statusTopPx = WindowInsets.statusBars.getTop(localDensity)

        PotsyBackground(
            modifier = Modifier.fillMaxSize(),
            // Смещение только текущей страницы (−1..1), а не суммарный индекс:
            // параллакс ограничен ±0.3w и акцент не уезжает за экран.
            spaceProgress = pageOffsetFraction,
            accent = backgroundAccent,
        ) {}

        HorizontalPager(
            state = pagerState,
            modifier = Modifier.fillMaxSize(),
        ) { page ->
            val offset =
                ((pagerState.currentPage - page) + pagerState.currentPageOffsetFraction)
                    .coerceIn(-1.5f, 1.5f)
            val clamped = offset.coerceIn(-1f, 1f)
            val scope = SpatialDeckScope(space = safeSpaces[page], pageOffset = offset)
            Box(
                modifier =
                    Modifier.fillMaxSize().graphicsLayer {
                        rotationY = -offset * 8f
                        val scale = 1f - 0.06f * abs(clamped)
                        scaleX = scale
                        scaleY = scale
                        cameraDistance = 16f * localDensity.density
                        alpha = 1f - 0.35f * abs(clamped)
                        transformOrigin =
                            TransformOrigin(if (offset > 0f) 1f else 0f, 0.5f)
                    }
            ) {
                scope.content()
            }
        }

        if (showAvatar) {
            // Hero-аватар перелетает и сжимается в мини-орбиту, растворённую в шапке.
            if (coreOffset > -0.999f && coreOffset < 0.999f) {
                val p = abs(coreOffset).coerceIn(0f, 1f)
                val heroPx = with(localDensity) { heroSize.toPx() }
                val miniPx = with(localDensity) { miniSize.toPx() }
                val heroCenterX = with(localDensity) { (maxW / 2).toPx() }
                val heroCenterY = with(localDensity) { (maxH * 0.30f).toPx() }
                val miniCenterX = with(localDensity) { (maxW - 44.dp).toPx() }
                val miniCenterY = statusTopPx + with(localDensity) { 86.dp.toPx() }
                val tx = (heroCenterX + (miniCenterX - heroCenterX) * p) - heroPx * 0.5f
                val ty = (heroCenterY + (miniCenterY - heroCenterY) * p) - heroPx * 0.5f
                val scale = 1f + (miniPx / heroPx - 1f) * p
                PotsyParticleAvatar(
                    state = avatarState,
                    modifier =
                        Modifier.size(heroSize).graphicsLayer {
                            translationX = tx
                            translationY = ty
                            scaleX = scale
                            scaleY = scale
                            alpha = (1f - p * 0.85f).coerceIn(0f, 1f)
                        },
                    levels = levels,
                    simulateAudio = simulateAudio,
                    particleCount = avatarParticleCount,
                    reducedMotion = reducedMotion,
                    onInteract = { latestHaptics.tap() },
                )
            }
            // Мини-версия в шапке появляется по мере ухода с CORE.
            if (abs(coreOffset) > 0.05f) {
                val p = abs(coreOffset).coerceIn(0f, 1f)
                val miniPx = with(localDensity) { miniSize.toPx() }
                val miniCenterX = with(localDensity) { (maxW - 44.dp).toPx() }
                val miniCenterY = statusTopPx + with(localDensity) { 86.dp.toPx() }
                MiniParticleAvatar(
                    state = avatarState,
                    modifier =
                        Modifier.size(miniSize).graphicsLayer {
                            translationX = miniCenterX - miniPx * 0.5f
                            translationY = miniCenterY - miniPx * 0.5f
                            alpha = (p * 1.2f).coerceIn(0f, 1f)
                        },
                    levels = levels,
                    reducedMotion = reducedMotion,
                )
            }
        }
    }
}

package com.potslab.potsy.core.designsystem.components

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.potslab.potsy.core.designsystem.theme.LocalPotsyColors
import com.potslab.potsy.core.designsystem.theme.LocalPotsyDimens
import com.potslab.potsy.core.designsystem.theme.LocalPotsyShapes
import com.potslab.potsy.core.designsystem.theme.LocalPotsyTypography
import com.potslab.potsy.core.designsystem.theme.LocalReducedMotion
import com.potslab.potsy.core.model.PotsySpace
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Morphing Command Dock (docs/02 §6): нижняя парящая капсула со стеклом и
 * неоновой гранью, центральная PTT-кнопка (удержание — запись, короткий тап —
 * голосовой режим), по бокам — иконки текущего пространства и раскрытия.
 *
 * Тап / свайп вверх / долгое нажатие раскрывает веер из 5 пространств
 * (`PULSE → CORE → STICKERS → VAULT → LINK`) с подписями и неоновыми
 * контурами; выбор — haptic + коллапс дока. Все действия в thumb-zone.
 */
@Composable
fun MorphingCommandDock(
    currentSpace: PotsySpace,
    onSpaceSelected: (PotsySpace) -> Unit,
    modifier: Modifier = Modifier,
    pttActive: Boolean = false,
    pttEnabled: Boolean = true,
    onPttPress: () -> Unit = {},
    onPttRelease: () -> Unit = {},
    expanded: Boolean = false,
    onExpandedChange: (Boolean) -> Unit = {},
    spaces: List<PotsySpace> = PotsySpace.entries,
    haptics: PotsyHaptics = rememberPotsyHaptics(),
) {
    val colors = LocalPotsyColors.current
    val typography = LocalPotsyTypography.current
    val dimens = LocalPotsyDimens.current
    val shapes = LocalPotsyShapes.current
    val reduced = LocalReducedMotion.current
    val density = LocalDensity.current

    val fanProgress by
        animateFloatAsState(
            targetValue = if (expanded) 1f else 0f,
            animationSpec =
                if (reduced) tween(durationMillis = 150)
                else spring(dampingRatio = 0.72f, stiffness = 340f),
            label = "dockFan",
        )
    val capsuleWidth by
        animateDpAsState(
            targetValue = if (expanded) 296.dp else 240.dp,
            animationSpec =
                if (reduced) tween(durationMillis = 150)
                else spring(dampingRatio = 0.8f, stiffness = 380f),
            label = "dockWidth",
        )

    var dragAccum by remember { mutableFloatStateOf(0f) }
    var pttPressed by remember { mutableStateOf(false) }
    val latestOnPttPress by rememberUpdatedState(onPttPress)
    val latestOnPttRelease by rememberUpdatedState(onPttRelease)
    val latestOnExpandedChange by rememberUpdatedState(onExpandedChange)
    val latestExpanded by rememberUpdatedState(expanded)

    Box(modifier = modifier, contentAlignment = Alignment.BottomCenter) {
        if (fanProgress > 0.02f && spaces.isNotEmpty()) {
            Box(
                modifier =
                    Modifier.align(Alignment.BottomCenter)
                        .offset(y = -dimens.dockHeight)
                        .width(320.dp)
                        .height(172.dp)
            ) {
                val itemWidth = 60.dp
                val radiusX = with(density) { 124.dp.toPx() }
                val radiusY = with(density) { 92.dp.toPx() }
                val lastIndex = (spaces.size - 1).coerceAtLeast(1)
                spaces.forEachIndexed { index, space ->
                    // Дуга 162°..18°: средний пункт (CORE) — вершина веера.
                    val angleDeg = 162f - index * (144f / lastIndex)
                    val angle = Math.toRadians(angleDeg.toDouble())
                    val dx = cos(angle).toFloat() * radiusX * fanProgress
                    val dy = -(sin(angle).toFloat() * radiusY * fanProgress)
                    val selected = space == currentSpace
                    val accent = colors.spaceAccent(space)
                    Column(
                        modifier =
                            Modifier.align(Alignment.BottomCenter)
                                .offset { IntOffset(dx.roundToInt(), dy.roundToInt()) }
                                .graphicsLayer {
                                    alpha = fanProgress
                                    val scale = 0.55f + 0.45f * fanProgress
                                    scaleX = scale
                                    scaleY = scale
                                    transformOrigin = TransformOrigin(0.5f, 1f)
                                }
                                .width(itemWidth)
                                .semantics { contentDescription = space.label }
                                .then(
                                    if (expanded) {
                                        Modifier.clickable {
                                            haptics.spaceSwipe()
                                            onSpaceSelected(space)
                                            latestOnExpandedChange(false)
                                        }
                                    } else {
                                        Modifier
                                    }
                                ),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        NeonReactiveBorder(
                            shape = shapes.circle,
                            colors =
                                if (selected) colors.gradientAgent
                                else listOf(accent, accent.copy(alpha = 0.45f)),
                            active = selected,
                            borderWidth = 1.dp,
                            glow = selected,
                        ) {
                            Box(
                                modifier =
                                    Modifier.size(52.dp)
                                        .clip(shapes.circle)
                                        .background(colors.glassElevated.copy(alpha = 0.80f)),
                                contentAlignment = Alignment.Center,
                            ) {
                                PotsyGlyphIcon(
                                    glyph = space.glyph(),
                                    color = if (selected) accent else colors.textPrimary,
                                    modifier = Modifier.size(22.dp),
                                )
                            }
                        }
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = space.label,
                            style = typography.monoMicro,
                            color = if (selected) accent else colors.textSecondary,
                            maxLines = 1,
                        )
                    }
                }
            }
        }

        NeonReactiveBorder(
            modifier =
                Modifier.width(capsuleWidth)
                    .height(dimens.dockHeight)
                    .pointerInput(expanded) {
                        detectTapGestures(
                            onTap = {
                                haptics.tap()
                                latestOnExpandedChange(!latestExpanded)
                            },
                            onLongPress = {
                                haptics.expand()
                                latestOnExpandedChange(!latestExpanded)
                            },
                        )
                    }
                    .pointerInput(expanded) {
                        detectDragGestures(
                            onDragStart = { dragAccum = 0f },
                            onDragEnd = {
                                if (dragAccum < -40f) {
                                    if (!latestExpanded) {
                                        haptics.expand()
                                        latestOnExpandedChange(true)
                                    }
                                } else if (dragAccum > 40f && latestExpanded) {
                                    haptics.expand()
                                    latestOnExpandedChange(false)
                                }
                                dragAccum = 0f
                            },
                            onDrag = { change, dragAmount ->
                                change.consume()
                                dragAccum += dragAmount.y
                            },
                        )
                    },
            shape = shapes.pill,
            colors = if (pttPressed || pttActive) colors.gradientRec else colors.gradientAgent,
            active = true,
            borderWidth = 1.2.dp,
        ) {
            Row(
                modifier =
                    Modifier.fillMaxSize()
                        .clip(shapes.pill)
                        .background(
                            Brush.verticalGradient(
                                listOf(
                                    colors.glassElevated.copy(alpha = 0.78f),
                                    colors.glassElevated.copy(alpha = 0.60f),
                                )
                            )
                        )
                        .padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                // Левая кнопка: текущее пространство / раскрытие веера.
                Box(
                    modifier =
                        Modifier.size(44.dp)
                            .clip(shapes.circle)
                            .clickable(onClickLabel = "Пространства") {
                                haptics.tap()
                                latestOnExpandedChange(!latestExpanded)
                            }
                            .semantics { contentDescription = "Пространства" },
                    contentAlignment = Alignment.Center,
                ) {
                    PotsyGlyphIcon(
                        glyph = currentSpace.glyph(),
                        color = colors.spaceAccent(currentSpace),
                        modifier = Modifier.size(20.dp),
                    )
                }

                // Центральная PTT-кнопка.
                val pttColors =
                    when {
                        !pttEnabled ->
                            listOf(
                                colors.textMuted.copy(alpha = 0.45f),
                                colors.textMuted.copy(alpha = 0.30f),
                            )
                        pttPressed || pttActive ->
                            listOf(colors.neonAmber, colors.neonPulseMagenta)
                        else -> listOf(colors.neonCyan, colors.neonViolet)
                    }
                Box(
                    modifier =
                        Modifier.size(54.dp)
                            .clip(shapes.circle)
                            .background(Brush.radialGradient(pttColors))
                            .semantics {
                                contentDescription = if (pttEnabled) "Голос / PTT" else "Голос недоступен"
                                if (!pttEnabled) disabled()
                            }
                            .pointerInput(pttEnabled) {
                                if (!pttEnabled) return@pointerInput
                                awaitEachGesture {
                                    val down = awaitFirstDown(requireUnconsumed = false)
                                    down.consume()
                                    pttPressed = true
                                    haptics.pttPressed()
                                    latestOnPttPress()
                                    val up = waitForUpOrCancellation()
                                    up?.consume()
                                    pttPressed = false
                                    haptics.pttReleased()
                                    latestOnPttRelease()
                                }
                            },
                    contentAlignment = Alignment.Center,
                ) {
                    PotsyGlyphIcon(
                        glyph = if (pttPressed || pttActive) PotsyGlyph.STOP else PotsyGlyph.MIC,
                        color = if (pttEnabled) colors.voidBlack else colors.textSecondary,
                        modifier = Modifier.size(24.dp),
                    )
                }

                // Правая кнопка: раскрыть/свернуть веер.
                Box(
                    modifier =
                        Modifier.size(44.dp)
                            .clip(shapes.circle)
                            .clickable(onClickLabel = "Раскрыть док") {
                                haptics.expand()
                                latestOnExpandedChange(!latestExpanded)
                            }
                            .semantics {
                                contentDescription = if (expanded) "Свернуть док" else "Раскрыть док"
                            },
                    contentAlignment = Alignment.Center,
                ) {
                    PotsyGlyphIcon(
                        glyph = if (expanded) PotsyGlyph.CHEVRON_DOWN else PotsyGlyph.CHEVRON_UP,
                        color = colors.textPrimary,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }
    }
}

package com.potslab.potsy.core.designsystem.avatar

import android.app.ActivityManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.potslab.potsy.core.common.AudioLevelBus
import com.potslab.potsy.core.designsystem.theme.LocalPotsyColors
import com.potslab.potsy.core.designsystem.theme.isSystemReducedMotion
import com.potslab.potsy.core.model.AudioLevel
import com.potslab.potsy.core.model.AvatarState
import kotlin.math.min
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.isActive

/**
 * 3D-облако частиц — живой центр интерфейса (docs/02 §3).
 *
 * Устройство рендера:
 * - [ParticleEngine] считает формы, пружинный морфинг, инерцию вращения и
 *   перспективную проекцию (scale = fov/(fov+z), DOF, bucket-sort по глубине);
 * - Canvas рисует частицы от дальних к ближним (`drawCircle`, цвет — градиент
 *   пары акцентов состояния по глубине/высоте частицы);
 * - на Android 13+ (API 33) сверху накладывается AGSL `RuntimeShader` glow через
 *   `RenderEffect.createRuntimeShaderEffect`; на Android 10–12 — радиальный
 *   градиент-фолбэк;
 * - кадры идут через `withFrameNanos` (цель 60–120 FPS), в фоне цикл стоит,
 *   при PowerSave/заряде < 20% и Reduced Motion бюджет частиц урезается.
 */
@Composable
fun PotsyParticleAvatar(
    state: AvatarState,
    modifier: Modifier = Modifier,
    levels: Flow<AudioLevel>? = null,
    simulateAudio: Boolean = false,
    particleCount: Int = ParticleBudget.auto(),
    reducedMotion: Boolean = isSystemReducedMotion(),
    onInteract: (() -> Unit)? = null,
) {
    val colors = LocalPotsyColors.current
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    val capacity = remember(particleCount) { particleCount.coerceIn(1, ParticleBudget.MAX_PARTICLES * 2) }
    val engine = remember(capacity) { ParticleEngine(capacity) }

    var inBackground by
        remember {
            mutableStateOf(!lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED))
        }
    DisposableEffect(lifecycleOwner) {
        val observer =
            LifecycleEventObserver { _, _ ->
                inBackground = !lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
            }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val economy = rememberPowerSaveState()
    val tier = remember(context) { detectDeviceTier(context) }

    LaunchedEffect(state) { engine.setState(state) }
    LaunchedEffect(reducedMotion) { engine.reducedMotion = reducedMotion }

    val activeCount =
        ParticleBudget.budgetFor(
                tier = tier,
                powerSave = economy,
                background = inBackground,
                reducedMotion = reducedMotion,
            )
            .coerceAtMost(capacity)
    LaunchedEffect(activeCount) { engine.resize(activeCount) }

    LaunchedEffect(levels) {
        levels?.collect { engine.setAudio(it) }
    }

    if (simulateAudio) {
        LaunchedEffect(state) {
            var tick = 0L
            while (isActive) {
                engine.setAudio(AudioLevelBus.syntheticLevel(state, tick))
                tick++
                delay(33L)
            }
        }
    }

    val frameTick = remember { mutableIntStateOf(0) }
    LaunchedEffect(state, reducedMotion, inBackground, activeCount) {
        if (inBackground) return@LaunchedEffect
        var last = 0L
        while (isActive) {
            val settled =
                withFrameNanos { now ->
                    val dt = if (last == 0L) 0.016f else ((now - last) / 1_000_000_000f).coerceIn(0f, 0.05f)
                    last = now
                    engine.step(dt, now / 1_000_000_000f)
                    frameTick.intValue += 1
                    reducedMotion && engine.isSettled()
                }
            if (settled) break
        }
    }

    val glow = remember { AvatarGlowEffect.createOrNull() }
    val palette = colors.avatarPalette(state)

    Box(
        modifier =
            modifier.graphicsLayer {
                renderEffect = glow?.effect
            }
    ) {
        Canvas(
            modifier =
                Modifier.fillMaxSize()
                    .semantics { contentDescription = "Аватар: ${state.name}" }
                    .pointerInput(engine) {
                        detectTapGestures { offset ->
                            engine.onTap(offset.x, offset.y, size.width.toFloat(), size.height.toFloat())
                            onInteract?.invoke()
                        }
                    }
                    .pointerInput(engine, reducedMotion) {
                        detectDragGestures(
                            onDragStart = { onInteract?.invoke() },
                            onDrag = { change, dragAmount ->
                                change.consume()
                                engine.drag(dragAmount.x, dragAmount.y)
                            },
                        )
                    }
        ) {
            frameTick.intValue // чтение в draw-фазе: перерисовка без рекомпозиции
            val w = size.width
            val h = size.height
            if (w <= 0f || h <= 0f) return@Canvas

            val n = engine.project(w, h)
            val primary = palette.first
            val secondary = palette.second
            val cx = w * 0.5f
            val cy = h * 0.5f

            if (glow != null) {
                val strength =
                    when (state) {
                        AvatarState.IDLE -> 0.45f
                        AvatarState.OFFLINE_ERROR -> 0.25f
                        else -> 0.62f
                    }
                glow.update(w, h, strength, engine.smoothedAudio.rms, primary)
            } else {
                // Фолбэк Android 10–11: мягкий радиальный ореол под облаком.
                val haloR = min(w, h) * (0.42f + 0.05f * engine.smoothedAudio.rms)
                drawCircle(
                    brush =
                        Brush.radialGradient(
                            colors =
                                listOf(
                                    primary.copy(alpha = 0.22f),
                                    secondary.copy(alpha = 0.08f),
                                    Color.Transparent,
                                ),
                            center = Offset(cx, cy),
                            radius = haloR,
                        ),
                    radius = haloR,
                    center = Offset(cx, cy),
                )
            }

            val margin = 24.dp.toPx()
            for (k in 0 until n) {
                val i = engine.order[k]
                val x = engine.screenX[i]
                val y = engine.screenY[i]
                if (x < -margin || x > w + margin || y < -margin || y > h + margin) continue
                val alpha = engine.screenAlpha[i]
                val color = lerp(primary, secondary, engine.screenShade[i]).copy(alpha = alpha)
                drawCircle(
                    color = color,
                    radius = engine.screenRadius[i],
                    center = Offset(x, y),
                )
            }

            if (state == AvatarState.THINKING && n > 40) {
                val arcColor = secondary.copy(alpha = 0.18f)
                val stroke = 1.dp.toPx()
                val arcs = min(24, n / 8)
                for (k in 0 until arcs) {
                    val a = engine.order[(k * 37 + 5) % n]
                    val b = engine.order[(k * 37 + 13) % n]
                    drawLine(
                        color = arcColor,
                        start = Offset(engine.screenX[a], engine.screenY[a]),
                        end = Offset(engine.screenX[b], engine.screenY[b]),
                        strokeWidth = stroke,
                    )
                }
            }
        }
    }
}

/** Мини-версия аватара для шапки Spatial Deck (меньше частиц — меньше бюджет). */
@Composable
fun MiniParticleAvatar(
    state: AvatarState,
    modifier: Modifier = Modifier,
    levels: Flow<AudioLevel>? = null,
    reducedMotion: Boolean = isSystemReducedMotion(),
) {
    PotsyParticleAvatar(
        state = state,
        modifier = modifier,
        levels = levels,
        simulateAudio = false,
        particleCount = ParticleBudget.MINI_PARTICLES,
        reducedMotion = reducedMotion,
    )
}

private fun detectDeviceTier(context: Context): ParticleTier {
    val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
    val lowRam = am?.isLowRamDevice ?: false
    val memoryMb = (am?.memoryClass ?: 256).toLong()
    val animatorScale =
        runCatching {
                Settings.Global.getFloat(
                    context.contentResolver,
                    Settings.Global.ANIMATOR_DURATION_SCALE,
                    1f,
                )
            }
            .getOrDefault(1f)
    return ParticleBudget.detectTier(
        maxMemoryBytes = memoryMb * 1024L * 1024L,
        animatorScale = animatorScale,
        lowRamDevice = lowRam,
    )
}

@Composable
private fun rememberPowerSaveState(): Boolean {
    val context = LocalContext.current
    var powerSave by remember { mutableStateOf(false) }
    var batteryLow by remember { mutableStateOf(false) }
    DisposableEffect(context) {
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        powerSave = pm?.isPowerSaveMode ?: false
        val filter =
            IntentFilter().apply {
                addAction(Intent.ACTION_BATTERY_CHANGED)
                addAction(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
            }
        val receiver =
            object : BroadcastReceiver() {
                override fun onReceive(c: Context?, intent: Intent?) {
                    when (intent?.action) {
                        Intent.ACTION_BATTERY_CHANGED -> {
                            val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
                            val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
                            if (level >= 0 && scale > 0) batteryLow = level * 100 / scale < 20
                        }
                        PowerManager.ACTION_POWER_SAVE_MODE_CHANGED -> {
                            powerSave = pm?.isPowerSaveMode ?: false
                        }
                    }
                }
            }
        val sticky = runCatching { context.registerReceiver(receiver, filter) }.getOrNull()
        if (sticky != null) receiver.onReceive(context, sticky)
        onDispose { runCatching { context.unregisterReceiver(receiver) } }
    }
    return powerSave || batteryLow
}

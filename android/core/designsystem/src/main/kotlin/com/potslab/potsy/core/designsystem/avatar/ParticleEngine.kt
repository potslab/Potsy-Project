package com.potslab.potsy.core.designsystem.avatar

import com.potslab.potsy.core.model.AudioLevel
import com.potslab.potsy.core.model.AvatarState
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Движок 3D-облака частиц: формы по состоянию, пружинный морфинг, инерция
 * вращения от drag, depth-of-field и перспективная проекция 3D→2D с
 * сортировкой по глубине (bucket sort O(N), от дальних к ближним).
 *
 * Чистый Kotlin — не зависит от Android/Compose, тестируется JVM-тестами.
 */
class ParticleEngine(val capacity: Int) {
    init {
        require(capacity > 0) { "capacity must be > 0" }
    }

    var activeCount: Int = capacity
        private set

    var state: AvatarState = AvatarState.IDLE
        private set

    /** Статичный мягкий режим: нет вращения/дыхания/реакции на звук. */
    var reducedMotion: Boolean = false

    private val pos = FloatArray(capacity * 3)
    private val vel = FloatArray(capacity * 3)
    private val baseShape = FloatArray(capacity * 3)
    private val target = FloatArray(capacity * 3)
    private val tmp = FloatArray(3)
    private val sizeJitter = FloatArray(capacity) { 0.75f + 0.5f * ((it * 37 + 11) % 23) / 23f }
    private val bucketOf = IntArray(capacity)
    private val bucketCounts = IntArray(DEPTH_BUCKETS)
    private val bucketCursor = IntArray(DEPTH_BUCKETS)

    var time: Float = 0f
        private set

    var yaw: Float = 0f
        private set

    var pitch: Float = 0f
        private set

    var yawVelocity: Float = 0f
        private set

    var pitchVelocity: Float = 0f
        private set

    var smoothedAudio: AudioLevel = AudioLevel.Silent
        private set

    private var tapPulse: Float = 0f
    private var rawAudio: AudioLevel = AudioLevel.Silent

    // Буферы результата project(): заполняются для индексов частиц.
    val order = IntArray(capacity)
    val screenX = FloatArray(capacity)
    val screenY = FloatArray(capacity)
    val screenRadius = FloatArray(capacity)
    val screenAlpha = FloatArray(capacity)
    val screenDepth = FloatArray(capacity)
    val screenShade = FloatArray(capacity)

    init {
        rebuildBaseShape()
        snapToTarget()
    }

    fun setState(newState: AvatarState) {
        if (newState == state) return
        state = newState
        rebuildBaseShape()
        computeTargets()
    }

    fun resize(count: Int) {
        val clamped = count.coerceIn(1, capacity)
        if (clamped == activeCount) return
        activeCount = clamped
        rebuildBaseShape()
        snapToTarget()
    }

    fun setAudio(level: AudioLevel) {
        rawAudio = level
    }

    fun drag(dxPx: Float, dyPx: Float) {
        if (reducedMotion) return
        yawVelocity = (yawVelocity + dxPx * DRAG_YAW_GAIN).coerceIn(-MAX_SPIN, MAX_SPIN)
        pitchVelocity = (pitchVelocity + dyPx * DRAG_PITCH_GAIN).coerceIn(-MAX_SPIN, MAX_SPIN)
    }

    fun onTap(px: Float, py: Float, width: Float, height: Float) {
        tapPulse = 1f
        if (!reducedMotion && width > 0f) {
            val nx = (px / width - 0.5f).coerceIn(-1f, 1f)
            yawVelocity = (yawVelocity + nx * 2.4f).coerceIn(-MAX_SPIN, MAX_SPIN)
        }
    }

    fun step(dtSeconds: Float, timeSeconds: Float) {
        val dt = dtSeconds.coerceIn(0f, 0.05f)
        time = timeSeconds
        val audioLerp = 1f - exp(-dt * 12f)
        smoothedAudio = lerpLevel(smoothedAudio, rawAudio, audioLerp)
        tapPulse *= exp(-dt * 4.5f)

        if (!reducedMotion) {
            yaw += (yawVelocity + autoSpinYaw(state)) * dt
            pitch += (pitchVelocity + autoSpinPitch(state)) * dt
            pitch = pitch.coerceIn(-1.15f, 1.15f)
            val decay = exp(-dt * 2.4f)
            yawVelocity *= decay
            pitchVelocity *= decay
        }

        computeTargets()
        // Критически задемпфированная пружина: ω²(x−target) − 2ω·v.
        val omega = omegaFor(state)
        val stiffness = omega * omega
        val damping = 2f * omega
        for (i in 0 until activeCount * 3) {
            val accel = stiffness * (target[i] - pos[i]) - damping * vel[i]
            var v = vel[i] + accel * dt
            var p = pos[i] + v * dt
            if (abs(p) > 6f) {
                p = p.coerceIn(-2f, 2f)
                v = 0f
            }
            vel[i] = v
            pos[i] = p
        }
    }

    fun isSettled(): Boolean {
        for (i in 0 until activeCount * 3) {
            if (abs(target[i] - pos[i]) > 0.002f || abs(vel[i]) > 0.01f) return false
        }
        return abs(yawVelocity) < 0.005f && abs(pitchVelocity) < 0.005f
    }

    fun snapToTarget() {
        computeTargets()
        for (i in 0 until activeCount * 3) {
            pos[i] = target[i]
            vel[i] = 0f
        }
    }

    fun x(index: Int): Float = pos[index * 3]

    fun y(index: Int): Float = pos[index * 3 + 1]

    fun z(index: Int): Float = pos[index * 3 + 2]

    /**
     * Перспективная проекция 3D→2D: `scale = fov / (fov + z)`, DOF (дальние
     * меньше и прозрачнее), сортировка по глубине от дальних к ближним.
     * Возвращает количество частиц в [order] (`0 until result`).
     */
    fun project(width: Float, height: Float, cameraFov: Float = CAMERA_FOV): Int {
        val n = activeCount
        val cx = width * 0.5f
        val cy = height * 0.5f
        val baseR = min(width, height) * 0.36f
        val cyaw = cos(yaw)
        val syaw = sin(yaw)
        val cp = cos(pitch)
        val sp = sin(pitch)
        bucketCounts.fill(0)

        for (i in 0 until n) {
            val i3 = i * 3
            val x0 = pos[i3]
            val y0 = pos[i3 + 1]
            val z0 = pos[i3 + 2]
            // Поворот вокруг Y (yaw), затем вокруг X (pitch).
            val x1 = x0 * cyaw + z0 * syaw
            val z1 = -x0 * syaw + z0 * cyaw
            val y2 = y0 * cp - z1 * sp
            val z2 = y0 * sp + z1 * cp

            val depth = z2.coerceIn(-DEPTH_EXTENT, DEPTH_EXTENT)
            val scale = cameraFov / (cameraFov + depth)
            // DOF: дальние частицы меньше и прозрачнее.
            val focus = 1f - 0.45f * min(1f, max(0f, depth) / 1.2f)
            val depthFade = 1f - 0.30f * ((depth + DEPTH_EXTENT) / (2f * DEPTH_EXTENT)).coerceIn(0f, 1f)

            screenX[i] = cx + x1 * scale * baseR
            screenY[i] = cy - y2 * scale * baseR
            screenRadius[i] = max(0.55f, baseR * 0.0135f * scale * focus * sizeJitter[i])
            screenAlpha[i] = ((0.30f + 0.65f * focus) * depthFade).coerceIn(0f, 1f)
            screenDepth[i] = depth
            screenShade[i] = ((y2 + 1f) * 0.5f).coerceIn(0f, 1f)

            // bucket 0 = самые дальние (maxDepth), последний = ближние.
            val t = (DEPTH_EXTENT - depth) / (2f * DEPTH_EXTENT)
            val bucket = (t * (DEPTH_BUCKETS - 1)).toInt().coerceIn(0, DEPTH_BUCKETS - 1)
            bucketOf[i] = bucket
            bucketCounts[bucket]++
        }

        var cursor = 0
        for (b in 0 until DEPTH_BUCKETS) {
            bucketCursor[b] = cursor
            cursor += bucketCounts[b]
        }
        for (i in 0 until n) {
            val b = bucketOf[i]
            order[bucketCursor[b]++] = i
        }
        return n
    }

    private fun rebuildBaseShape() {
        val n = activeCount
        for (i in 0 until n) {
            AvatarShapes.fill(state, i, n, tmp)
            val i3 = i * 3
            baseShape[i3] = tmp[0]
            baseShape[i3 + 1] = tmp[1]
            baseShape[i3 + 2] = tmp[2]
        }
    }

    private fun computeTargets() {
        val n = activeCount
        val a = smoothedAudio
        val t = time
        val pi = PI.toFloat()
        for (i in 0 until n) {
            val i3 = i * 3
            val bx = baseShape[i3]
            val by = baseShape[i3 + 1]
            val bz = baseShape[i3 + 2]
            var tx = bx
            var ty = by
            var tz = bz
            if (!reducedMotion) {
                when (state) {
                    AvatarState.IDLE -> {
                        val phase = (t % 5f) / 5f
                        val impulse = if (phase < 0.14f) sin(phase / 0.14f * pi) * 0.10f else 0f
                        val s = 1f + 0.035f * sin(t * 0.9f + i * 0.017f) + impulse + tapPulse * 0.16f
                        tx = bx * s
                        ty = by * s
                        tz = bz * s
                    }
                    AvatarState.LISTENING -> {
                        val pull = 1f - 0.38f * a.rms * (0.35f + 0.65f * a.low)
                        val wave = 0.14f * a.mid * sin(by * 7f - t * 6f)
                        val radial = pull * (1f + tapPulse * 0.14f)
                        tx = bx * radial
                        ty = by * (1f - 0.10f * a.low) + wave
                        tz = bz * radial
                    }
                    AvatarState.THINKING -> {
                        val s = 1f + 0.05f * a.rms + 0.03f * sin(t * 1.7f + by * 2f) + tapPulse * 0.10f
                        tx = bx * s
                        ty = by * s
                        tz = bz * s
                    }
                    AvatarState.SPEAKING -> {
                        val pulse =
                            0.12f * a.rms +
                                0.16f * a.rms * sin(by * 5f + t * 8f) +
                                0.06f * a.high * sin(bx * 4f - t * 9f)
                        val s = 1f + pulse + tapPulse * 0.12f
                        tx = bx * s
                        ty = by * s
                        tz = bz * s
                    }
                    AvatarState.AMBIENT_REC -> {
                        val s = 1f + 0.055f * sin(t * 1.6f) + 0.05f * a.rms + tapPulse * 0.10f
                        tx = bx * s
                        ty = by * s
                        tz = bz * s
                    }
                    AvatarState.CALL_ACTIVE -> {
                        val s = 1f + 0.05f * a.rms + 0.07f * a.rms * sin(by * 9f - t * 7f) + tapPulse * 0.10f
                        tx = bx * s
                        ty = by * s
                        tz = bz * s
                    }
                    AvatarState.OFFLINE_ERROR -> {
                        val s = 1f + 0.02f * sin(t * 0.5f + i * 0.11f)
                        tx = bx * s + 0.055f * sin(t * 0.7f + i * 0.37f)
                        ty = by * s + 0.055f * cos(t * 0.6f + i * 0.51f)
                        tz = bz * s + 0.045f * sin(t * 0.8f + i * 0.23f)
                    }
                }
            }
            target[i3] = tx
            target[i3 + 1] = ty
            target[i3 + 2] = tz
        }
    }

    companion object {
        const val CAMERA_FOV: Float = 3.2f
        const val DEPTH_EXTENT: Float = 1.5f
        const val DEPTH_BUCKETS: Int = 48

        private const val MAX_SPIN: Float = 6f
        private const val DRAG_YAW_GAIN: Float = 0.012f
        private const val DRAG_PITCH_GAIN: Float = 0.008f

        /** Скорость пружины морфинга 2.5–5 с⁻¹ (docs/02 §3.1). */
        fun omegaFor(state: AvatarState): Float =
            when (state) {
                AvatarState.IDLE -> 2.6f
                AvatarState.LISTENING -> 4.6f
                AvatarState.THINKING -> 3.4f
                AvatarState.SPEAKING -> 5.0f
                AvatarState.AMBIENT_REC -> 3.2f
                AvatarState.CALL_ACTIVE -> 4.2f
                AvatarState.OFFLINE_ERROR -> 2.5f
            }

        /** Медленное орбитальное вращение сцены, рад/с. */
        fun autoSpinYaw(state: AvatarState): Float =
            when (state) {
                AvatarState.IDLE -> 0.14f
                AvatarState.LISTENING -> 0.10f
                AvatarState.THINKING -> 0.32f
                AvatarState.SPEAKING -> 0.16f
                AvatarState.AMBIENT_REC -> 0.12f
                AvatarState.CALL_ACTIVE -> 0.08f
                AvatarState.OFFLINE_ERROR -> 0.03f
            }

        /** Вращение по второй оси (THINKING крутится по двум осям). */
        fun autoSpinPitch(state: AvatarState): Float =
            when (state) {
                AvatarState.THINKING -> 0.24f
                AvatarState.OFFLINE_ERROR -> 0.05f
                else -> 0f
            }

        fun lerpLevel(from: AudioLevel, to: AudioLevel, fraction: Float): AudioLevel {
            val f = fraction.coerceIn(0f, 1f)
            return AudioLevel(
                rms = from.rms + (to.rms - from.rms) * f,
                low = from.low + (to.low - from.low) * f,
                mid = from.mid + (to.mid - from.mid) * f,
                high = from.high + (to.high - from.high) * f,
            )
        }
    }
}

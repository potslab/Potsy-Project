package com.potslab.potsy.core.designsystem.avatar

import com.google.common.truth.Truth.assertThat
import com.potslab.potsy.core.model.AudioLevel
import com.potslab.potsy.core.model.AvatarState
import kotlin.math.abs
import org.junit.Test

class ParticleEngineTest {
    private fun stepMany(engine: ParticleEngine, seconds: Float, startTime: Float = 0f): Float {
        val dt = 1f / 60f
        var time = startTime
        val steps = (seconds / dt).toInt()
        repeat(steps) {
            time += dt
            engine.step(dt, time)
        }
        return time
    }

    @Test
    fun morphing_springConvergesAfterStateChange() {
        val engine = ParticleEngine(400)
        engine.reducedMotion = true
        val before = FloatArray(400) { engine.x(it) }
        assertThat(engine.state).isEqualTo(AvatarState.IDLE)
        engine.setState(AvatarState.LISTENING)
        assertThat(engine.isSettled()).isFalse()
        stepMany(engine, 4f)
        assertThat(engine.isSettled()).isTrue()
        // Форма изменилась: хотя бы часть частиц сместилась от старой сферы.
        var maxDelta = 0f
        for (i in 0 until 400) {
            maxDelta = maxOf(maxDelta, abs(engine.x(i) - before[i]))
        }
        assertThat(maxDelta).isGreaterThan(0.1f)
    }

    @Test
    fun stateChange_betweenAllStatesSettles() {
        val engine = ParticleEngine(300)
        engine.reducedMotion = true
        for (state in AvatarState.entries) {
            engine.setState(state)
            stepMany(engine, 5f, startTime = 10f)
            assertThat(engine.isSettled()).isTrue()
        }
    }

    @Test
    fun drag_rotatesSceneAndInertiaDecays() {
        val engine = ParticleEngine(200)
        engine.drag(120f, 40f)
        assertThat(engine.yawVelocity).isGreaterThan(0f)
        assertThat(engine.pitchVelocity).isGreaterThan(0f)
        engine.step(1f / 60f, 0.016f)
        assertThat(engine.yaw).isGreaterThan(0f)
        val velocityAfterFirstStep = abs(engine.yawVelocity)
        stepMany(engine, 1f)
        assertThat(abs(engine.yawVelocity)).isLessThan(velocityAfterFirstStep)
    }

    @Test
    fun reducedMotion_disablesDragAndTimeAnimation() {
        val engine = ParticleEngine(400)
        engine.reducedMotion = true
        engine.drag(200f, 200f)
        assertThat(engine.yawVelocity).isEqualTo(0f)
        engine.setState(AvatarState.SPEAKING)
        stepMany(engine, 4f)
        assertThat(engine.isSettled()).isTrue()
        val snapshot = FloatArray(400) { engine.x(it) }
        stepMany(engine, 2f, startTime = 30f)
        for (i in 0 until 400) {
            assertThat(engine.x(i)).isWithin(1e-4f).of(snapshot[i])
        }
        assertThat(engine.yaw).isWithin(1e-5f).of(0f)
    }

    @Test
    fun project_sortsByDepthAndIncludesEveryParticle() {
        val engine = ParticleEngine(700)
        val count = engine.project(900f, 900f)
        assertThat(count).isEqualTo(700)
        val seen = BooleanArray(700)
        val bucketSpan = 2f * ParticleEngine.DEPTH_EXTENT / (ParticleEngine.DEPTH_BUCKETS - 1)
        for (k in 0 until count) {
            val index = engine.order[k]
            assertThat(index).isIn(0 until 700)
            seen[index] = true
            if (k + 1 < count) {
                // Bucket sort O(N): внутри одного бакета порядок произволен,
                // но между бакетами глубина строго не возрастает.
                assertThat(engine.screenDepth[engine.order[k]])
                    .isAtLeast(engine.screenDepth[engine.order[k + 1]] - bucketSpan - 1e-4f)
            }
        }
        assertThat(seen.all { it }).isTrue()
        // Первый бакет (самые дальние) и последний (ближние) действительно разнесены.
        assertThat(engine.screenDepth[engine.order[0]])
            .isAtLeast(engine.screenDepth[engine.order[count - 1]])
    }

    @Test
    fun project_depthOfFieldMakesFarParticlesSmallerAndMoreTransparent() {
        val engine = ParticleEngine(800)
        engine.project(1000f, 1000f)
        var nearIndex = 0
        var farIndex = 0
        for (i in 1 until 800) {
            if (engine.screenDepth[i] < engine.screenDepth[nearIndex]) nearIndex = i
            if (engine.screenDepth[i] > engine.screenDepth[farIndex]) farIndex = i
        }
        assertThat(engine.screenDepth[nearIndex]).isLessThan(-0.9f)
        assertThat(engine.screenDepth[farIndex]).isGreaterThan(0.9f)
        assertThat(engine.screenAlpha[farIndex]).isLessThan(engine.screenAlpha[nearIndex])
        assertThat(engine.screenRadius[farIndex]).isLessThan(engine.screenRadius[nearIndex])
        // Проекция остаётся в разумных пределах экрана.
        for (i in 0 until 800) {
            assertThat(engine.screenX[i].isFinite()).isTrue()
            assertThat(engine.screenY[i].isFinite()).isTrue()
            assertThat(engine.screenRadius[i]).isAtLeast(0.55f)
        }
    }

    @Test
    fun audio_isSmoothedAndInfluencesListeningShape() {
        val engine = ParticleEngine(300)
        engine.reducedMotion = false
        engine.setState(AvatarState.LISTENING)
        engine.setAudio(AudioLevel(rms = 1f, low = 1f, mid = 0.8f, high = 0.5f))
        stepMany(engine, 1f)
        assertThat(engine.smoothedAudio.rms).isWithin(0.05f).of(1f)
        val loudSnapshot = FloatArray(300) { engine.x(it) }
        engine.setAudio(AudioLevel.Silent)
        stepMany(engine, 2f)
        assertThat(engine.smoothedAudio.rms).isLessThan(0.05f)
        var maxDelta = 0f
        for (i in 0 until 300) {
            maxDelta = maxOf(maxDelta, abs(engine.x(i) - loudSnapshot[i]))
        }
        assertThat(maxDelta).isGreaterThan(0.02f)
    }

    @Test
    fun resize_changesActiveCountAndProjection() {
        val engine = ParticleEngine(600)
        engine.resize(250)
        assertThat(engine.activeCount).isEqualTo(250)
        assertThat(engine.project(800f, 800f)).isEqualTo(250)
        engine.resize(10_000)
        assertThat(engine.activeCount).isEqualTo(600)
    }

    @Test
    fun omegaFor_staysInSpecRange() {
        for (state in AvatarState.entries) {
            val omega = ParticleEngine.omegaFor(state)
            assertThat(omega).isAtLeast(2.5f)
            assertThat(omega).isAtMost(5.0f)
        }
    }
}

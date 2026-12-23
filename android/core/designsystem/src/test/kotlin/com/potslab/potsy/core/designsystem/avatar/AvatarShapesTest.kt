package com.potslab.potsy.core.designsystem.avatar

import com.google.common.truth.Truth.assertThat
import com.potslab.potsy.core.model.AvatarState
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sqrt
import org.junit.Test

class AvatarShapesTest {
    private val out = FloatArray(3)

    @Test
    fun fibonacciSphere_isUnitSphereAndDeterministic() {
        val count = 500
        var previousY = 2f
        for (i in 0 until count) {
            AvatarShapes.fibonacciSphere(i, count, out)
            val len = sqrt(out[0] * out[0] + out[1] * out[1] + out[2] * out[2])
            assertThat(len).isWithin(1e-3f).of(1f)
            assertThat(out[1]).isLessThan(previousY)
            previousY = out[1]
        }
        AvatarShapes.fibonacciSphere(17, count, out)
        val (x, y, z) = Triple(out[0], out[1], out[2])
        AvatarShapes.fibonacciSphere(17, count, out)
        assertThat(out[0]).isEqualTo(x)
        assertThat(out[1]).isEqualTo(y)
        assertThat(out[2]).isEqualTo(z)
    }

    @Test
    fun funnelRingRadius_matchesFormulaFromSpec() {
        assertThat(AvatarShapes.funnelRingRadius(0.0)).isWithin(1e-6).of(0.45)
        assertThat(AvatarShapes.funnelRingRadius(0.5)).isWithin(1e-6).of(1.0 - 0.55 * 0.5)
        assertThat(AvatarShapes.funnelRingRadius(1.0)).isWithin(1e-6).of(1.0)
        assertThat(AvatarShapes.funnelRingRadius(-1.0)).isWithin(1e-6).of(1.0)
    }

    @Test
    fun funnel_isNarrowerNearTheMiddleThanAtTheEnds() {
        val count = 800
        var centerSum = 0.0
        var centerCount = 0
        var edgeSum = 0.0
        var edgeCount = 0
        for (i in 0 until count) {
            AvatarShapes.funnel(i, count, out)
            val radial = sqrt(out[0] * out[0] + out[2] * out[2])
            val y = abs(out[1])
            val clamp = sqrt((1.0 - y * y).coerceAtLeast(0.0))
            val limit = AvatarShapes.funnelRingRadius(y.toDouble()) * clamp
            assertThat(radial.toDouble()).isAtMost(limit + 1e-3)
            if (clamp < 0.05) continue
            val ratio = radial / clamp
            if (y < 0.2f) {
                centerSum += ratio
                centerCount++
            } else if (y > 0.75f) {
                edgeSum += ratio
                edgeCount++
            }
        }
        assertThat(centerCount).isGreaterThan(0)
        assertThat(edgeCount).isGreaterThan(0)
        assertThat(centerSum / centerCount).isWithin(0.03).of(0.505)
        assertThat(edgeSum / edgeCount).isGreaterThan(0.8)
        assertThat(centerSum / centerCount).isLessThan(edgeSum / edgeCount)
    }

    @Test
    fun icosahedron_verticesUnitAndSurfaceWithinPolyhedronBounds() {
        val vertices = AvatarShapes.icosahedronVertices()
        assertThat(vertices).hasSize(12)
        for (v in vertices) {
            val len = sqrt(v[0] * v[0] + v[1] * v[1] + v[2] * v[2])
            assertThat(len).isWithin(1e-6).of(1.0)
        }
        val inradius = AvatarShapes.icosahedronInradius()
        // Радиус вписанной сферы единичного икосаэдра ≈ 0.7947.
        assertThat(inradius).isWithin(0.05).of(0.7947)
        val count = 1000
        var minR = Double.MAX_VALUE
        var maxR = 0.0
        for (i in 0 until count) {
            AvatarShapes.icosahedron(i, count, out)
            val r = sqrt((out[0] * out[0] + out[1] * out[1] + out[2] * out[2]).toDouble())
            minR = minOf(minR, r)
            maxR = maxOf(maxR, r)
        }
        assertThat(minR).isAtLeast(inradius - 0.02)
        assertThat(maxR).isAtMost(1.02)
        assertThat(maxR).isAtLeast(0.93)
    }

    @Test
    fun sphericalHarmonic_isFiniteAndNonUniform() {
        val count = 600
        var minR = Double.MAX_VALUE
        var maxR = 0.0
        for (i in 0 until count) {
            AvatarShapes.sphericalHarmonic(i, count, out)
            val r = sqrt((out[0] * out[0] + out[1] * out[1] + out[2] * out[2]).toDouble())
            assertThat(r.isFinite()).isTrue()
            minR = minOf(minR, r)
            maxR = maxOf(maxR, r)
        }
        assertThat(minR).isAtLeast(0.3)
        assertThat(maxR).isAtMost(1.8)
        assertThat(maxR - minR).isGreaterThan(0.12)
    }

    @Test
    fun realHarmonic_matchesKnownValues() {
        // Y_2^0(0) = sqrt(5/(4π)).
        assertThat(AvatarShapes.realHarmonic(2, 0, 0.0, 0.0))
            .isWithin(1e-6)
            .of(sqrt(5.0 / (4.0 * PI)))
        // Y_1^0(θ) = sqrt(3/(4π))·cosθ.
        assertThat(AvatarShapes.realHarmonic(1, 0, 0.0, 0.0))
            .isWithin(1e-6)
            .of(sqrt(3.0 / (4.0 * PI)))
        assertThat(AvatarShapes.realHarmonic(1, 0, PI / 2, 0.0)).isWithin(1e-6).of(0.0)
    }

    @Test
    fun ring_isTorusWithMajor0Point78AndMinor0Point12() {
        val count = 720
        for (i in 0 until count) {
            AvatarShapes.ring(i, count, out)
            val radial = sqrt((out[0] * out[0] + out[1] * out[1]).toDouble())
            assertThat(radial).isAtLeast(AvatarShapes.TORUS_MAJOR_R - AvatarShapes.TORUS_MINOR_R - 1e-3)
            assertThat(radial).isAtMost(AvatarShapes.TORUS_MAJOR_R + AvatarShapes.TORUS_MINOR_R + 1e-3)
            assertThat(abs(out[2].toDouble())).isAtMost(AvatarShapes.TORUS_MINOR_R + 1e-3)
        }
    }

    @Test
    fun ringShapes_haveNonDegenerateYProjection() {
        // P1-1: кольцо в плоскости XY должно иметь значительный разброс по Y в проекции
        // на камеру (взгляд вдоль Z); вырождение в полосу даёт Y-разброс ~minorR (0.12).
        for (state in listOf(AvatarState.AMBIENT_REC, AvatarState.CALL_ACTIVE)) {
            val count = 1200
            var minY = Float.MAX_VALUE
            var maxY = -Float.MAX_VALUE
            for (i in 0 until count) {
                AvatarShapes.fill(state, i, count, out)
                minY = minOf(minY, out[1])
                maxY = maxOf(maxY, out[1])
            }
            val ySpread = maxY - minY
            assertThat(ySpread).isGreaterThan(0.9f)
        }
    }

    @Test
    fun doubleRing_hasCoreInnerAndOuterRings() {
        val count = 1600
        var core = 0
        var inner = 0
        var outer = 0
        for (i in 0 until count) {
            AvatarShapes.doubleRing(i, count, out)
            val r = sqrt((out[0] * out[0] + out[1] * out[1] + out[2] * out[2]).toDouble())
            when {
                i % 16 == 0 -> {
                    core++
                    assertThat(r).isAtMost(0.20)
                }
                i % 3 == 0 -> {
                    inner++
                    assertThat(r).isWithin(0.10).of(0.46)
                }
                else -> {
                    outer++
                    assertThat(r).isWithin(0.12).of(0.82)
                }
            }
        }
        assertThat(core).isGreaterThan(0)
        assertThat(inner).isGreaterThan(0)
        assertThat(outer).isGreaterThan(0)
    }

    @Test
    fun scatterCloud_staysInCloudBounds() {
        val count = 700
        for (i in 0 until count) {
            AvatarShapes.scatterCloud(i, count, out)
            val r = sqrt((out[0] * out[0] + out[1] * out[1] + out[2] * out[2]).toDouble())
            assertThat(r).isAtLeast(0.40)
            assertThat(r).isAtMost(1.25)
        }
    }

    @Test
    fun fill_allStatesAreFiniteAndBounded() {
        val count = 400
        for (state in AvatarState.entries) {
            for (i in 0 until count) {
                AvatarShapes.fill(state, i, count, out)
                for (component in out) {
                    assertThat(component.isFinite()).isTrue()
                    assertThat(abs(component)).isAtMost(1.7f)
                }
            }
        }
    }
}

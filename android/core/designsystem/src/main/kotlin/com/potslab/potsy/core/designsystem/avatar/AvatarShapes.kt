package com.potslab.potsy.core.designsystem.avatar

import com.potslab.potsy.core.model.AvatarState
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Математика 3D-форм аватара (docs/02 §3.1). Координаты нормированы в −1..1.
 * Чистый Kotlin без Android-зависимостей — тестируется JVM-юнит-тестами.
 */
object AvatarShapes {
    /** Золотой угол: π(3 − √5). */
    const val GOLDEN_ANGLE: Double = 2.399963229728653

    const val TORUS_MAJOR_R: Double = 0.78
    const val TORUS_MINOR_R: Double = 0.12

    fun fill(state: AvatarState, index: Int, count: Int, out: FloatArray) {
        require(out.size >= 3) { "out must hold at least 3 floats" }
        when (state) {
            AvatarState.IDLE -> fibonacciSphere(index, count, out)
            AvatarState.LISTENING -> funnel(index, count, out)
            AvatarState.THINKING -> icosahedron(index, count, out)
            AvatarState.SPEAKING -> sphericalHarmonic(index, count, out)
            AvatarState.AMBIENT_REC -> ring(index, count, out)
            AvatarState.CALL_ACTIVE -> doubleRing(index, count, out)
            AvatarState.OFFLINE_ERROR -> scatterCloud(index, count, out)
        }
    }

    /** Сфера Фибоначчи: y = 1 − 2(i+0.5)/N, φ = i·goldenAngle, r = 1. */
    fun fibonacciSphere(index: Int, count: Int, out: FloatArray) {
        val n = count.coerceAtLeast(1)
        val y = 1.0 - 2.0 * (index + 0.5) / n
        val radial = sqrt((1.0 - y * y).coerceAtLeast(0.0))
        val theta = index * GOLDEN_ANGLE
        out[0] = (cos(theta) * radial).toFloat()
        out[1] = y.toFloat()
        out[2] = (sin(theta) * radial).toFloat()
    }

    /**
     * Воронка: `ring(y) = 1 − 0.55·(1 − |y|)` (docs/02 §3.1), закрутка по спирали
     * (сдвиг фазы θ пропорционален y), замкнутая на полюсах.
     */
    fun funnel(index: Int, count: Int, out: FloatArray) {
        val n = count.coerceAtLeast(1)
        val y = 1.0 - 2.0 * (index + 0.5) / n
        val ring = 1.0 - 0.55 * (1.0 - abs(y))
        val clamp = sqrt((1.0 - y * y).coerceAtLeast(0.0))
        val theta = index * GOLDEN_ANGLE + y * 3.2
        val radial = ring * clamp
        out[0] = (cos(theta) * radial).toFloat()
        out[1] = y.toFloat()
        out[2] = (sin(theta) * radial).toFloat()
    }

    /** Радиус воронки без учёта √(1−y²) — тестируемая формула из спека. */
    fun funnelRingRadius(y: Double): Double = 1.0 - 0.55 * (1.0 - abs(y))

    /**
     * Икосаэдр: вершины + точки на рёбрах (каждая 5-я) + точки на гранях
     * (проекция направления сферы Фибоначчи на поверхность многогранника).
     */
    fun icosahedron(index: Int, count: Int, out: FloatArray) {
        val n = count.coerceAtLeast(1)
        if (index % 5 == 0) {
            val edge = ICO_EDGES[(index / 5) % ICO_EDGES.size]
            val v0 = ICO_VERTS[edge[0]]
            val v1 = ICO_VERTS[edge[1]]
            val t = hash01(index, 7)
            out[0] = (v0[0] + (v1[0] - v0[0]) * t).toFloat()
            out[1] = (v0[1] + (v1[1] - v0[1]) * t).toFloat()
            out[2] = (v0[2] + (v1[2] - v0[2]) * t).toFloat()
            return
        }
        val y = 1.0 - 2.0 * (index + 0.5) / n
        val radial = sqrt((1.0 - y * y).coerceAtLeast(0.0))
        val theta = index * GOLDEN_ANGLE
        val dx = cos(theta) * radial
        val dy = y
        val dz = sin(theta) * radial
        var best = 0.0
        for (face in ICO_FACES) {
            val d = face[0] * dx + face[1] * dy + face[2] * dz
            if (d > best) best = d
        }
        val scale = ICO_INRADIUS / max(best, 1e-6)
        out[0] = (dx * scale).toFloat()
        out[1] = (dy * scale).toFloat()
        out[2] = (dz * scale).toFloat()
    }

    /** Гармонический резонансный шар: r = 1 + 0.38·(0.9·Y₂⁰ + 0.75·Y₃² + 0.55·Y₄⁰). */
    fun sphericalHarmonic(index: Int, count: Int, out: FloatArray) {
        val n = count.coerceAtLeast(1)
        val y = 1.0 - 2.0 * (index + 0.5) / n
        val theta = acos(y.coerceIn(-1.0, 1.0))
        val phi = index * GOLDEN_ANGLE
        val harmonic =
            0.9 * realHarmonic(2, 0, theta, phi) +
                0.75 * realHarmonic(3, 2, theta, phi) +
                0.55 * realHarmonic(4, 0, theta, phi)
        val r = 1.0 + 0.38 * harmonic
        val sinTheta = sin(theta)
        out[0] = (r * sinTheta * cos(phi)).toFloat()
        out[1] = (r * cos(theta)).toFloat()
        out[2] = (r * sinTheta * sin(phi)).toFloat()
    }

    /** Тор-кольцо: majorR=0.78, minorR=0.12, ось кольца — Y. */
    fun ring(index: Int, count: Int, out: FloatArray) {
        val n = count.coerceAtLeast(1)
        val u = 2.0 * PI * index / n
        val v = GOLDEN_ANGLE * index
        torusPoint(u, v, TORUS_MAJOR_R, TORUS_MINOR_R, out)
    }

    /** Двойное кольцо + центральное ядро (ядро — каждая 16-я частица). */
    fun doubleRing(index: Int, count: Int, out: FloatArray) {
        val n = count.coerceAtLeast(1)
        val coreEvery = 16
        if (index % coreEvery == 0) {
            val k = index / coreEvery
            val coreCount = ((n + coreEvery - 1) / coreEvery).coerceAtLeast(1)
            val y = 1.0 - 2.0 * (k + 0.5) / coreCount
            val radial = sqrt((1.0 - y * y).coerceAtLeast(0.0))
            val theta = k * GOLDEN_ANGLE
            val r = 0.18
            out[0] = (cos(theta) * radial * r).toFloat()
            out[1] = (y * r).toFloat()
            out[2] = (sin(theta) * radial * r).toFloat()
            return
        }
        val u = 2.0 * PI * index / n
        val v = GOLDEN_ANGLE * index
        if (index % 3 == 0) {
            torusPoint(u * 2.0, v, 0.46, 0.06, out)
        } else {
            torusPoint(u, v, 0.82, 0.08, out)
        }
    }

    /** Рассеянное дрейфующее облако: детерминированный псевдослучайный шар r∈[0.55,1.15]. */
    fun scatterCloud(index: Int, count: Int, out: FloatArray) {
        val u = hash01(index, 1) * 2.0 - 1.0
        val phi = hash01(index, 2) * 2.0 * PI
        val rr = 0.55 + 0.60 * hash01(index, 3)
        val s = sqrt((1.0 - u * u).coerceAtLeast(0.0))
        out[0] = (cos(phi) * s * rr).toFloat()
        out[1] = (u * rr * 0.85).toFloat()
        out[2] = (sin(phi) * s * rr).toFloat()
    }

    /**
     * Тор-кольцо в плоскости XY (ось кольца — Z): камера смотрит вдоль Z, поэтому проекция
     * читается кольцом, а не вырождается в горизонтальную полосу (docs/02 §3.1, P1-1).
     */
    fun torusPoint(u: Double, v: Double, majorR: Double, minorR: Double, out: FloatArray) {
        val tube = majorR + minorR * cos(v)
        out[0] = (tube * cos(u)).toFloat()
        out[1] = (tube * sin(u)).toFloat()
        out[2] = (minorR * sin(v)).toFloat()
    }

    fun icosahedronVertices(): List<DoubleArray> = ICO_VERTS

    fun icosahedronInradius(): Double = ICO_INRADIUS

    /** Присоединённая функция Лежандра P_l^m(x) для малых l,m. */
    fun associatedLegendre(l: Int, m: Int, x: Double): Double {
        var pmm = 1.0
        if (m > 0) {
            val somx2 = sqrt(((1.0 - x) * (1.0 + x)).coerceAtLeast(0.0))
            var fact = 1.0
            for (k in 1..m) {
                pmm *= -fact * somx2
                fact += 2.0
            }
        }
        if (l == m) return pmm
        var pmmp1 = x * (2 * m + 1) * pmm
        if (l == m + 1) return pmmp1
        var pll = 0.0
        for (ll in (m + 2)..l) {
            pll = ((2 * ll - 1) * x * pmmp1 - (ll + m - 1) * pmm) / (ll - m)
            pmm = pmmp1
            pmmp1 = pll
        }
        return pll
    }

    /** Вещественная сферическая гармоника Y_l^m (m может быть отрицательным). */
    fun realHarmonic(l: Int, m: Int, theta: Double, phi: Double): Double {
        val absM = abs(m)
        if (absM > l) return 0.0
        val norm = sqrt((2 * l + 1) / (4.0 * PI) * factorial(l - absM) / factorial(l + absM))
        val p = associatedLegendre(l, absM, cos(theta))
        val angular = if (m >= 0) cos(absM * phi) else sin(absM * phi)
        return norm * p * angular
    }

    fun factorial(n: Int): Double {
        var f = 1.0
        for (i in 2..n) f *= i.toDouble()
        return f
    }

    /** Детерминированный 64-битный хэш → [0,1). */
    fun hash01(index: Int, salt: Int): Double {
        var x = index * 374761393 + salt * 668265263
        x = (x xor (x ushr 13)) * 1274126177
        x = x xor (x ushr 16)
        return ((x ushr 1) and 0x7fffffff).toDouble() / 0x7fffffff.toDouble()
    }

    private fun normalize(x: Double, y: Double, z: Double): DoubleArray {
        val len = sqrt(x * x + y * y + z * z)
        return doubleArrayOf(x / len, y / len, z / len)
    }

    private val ICO_VERTS: List<DoubleArray> =
        buildList {
            val p = (1.0 + sqrt(5.0)) / 2.0
            val signs = listOf(-1.0, 1.0)
            for (s1 in signs) {
                for (s2 in signs) {
                    add(normalize(0.0, s1, s2 * p))
                    add(normalize(s1, s2 * p, 0.0))
                    add(normalize(s2 * p, 0.0, s1))
                }
            }
        }

    private val ICO_EDGES: List<IntArray> =
        buildList {
            for (i in ICO_VERTS.indices) {
                for (j in (i + 1) until ICO_VERTS.size) {
                    val a = ICO_VERTS[i]
                    val b = ICO_VERTS[j]
                    val dx = a[0] - b[0]
                    val dy = a[1] - b[1]
                    val dz = a[2] - b[2]
                    val dist = sqrt(dx * dx + dy * dy + dz * dz)
                    // Ребро единичного икосаэдра ≈ 1.0515, следующая дистанция ≈ 1.701.
                    if (dist < 1.2) add(intArrayOf(i, j))
                }
            }
        }

    private val ICO_FACES: List<DoubleArray> =
        buildList {
            val adjacent = Array(ICO_VERTS.size) { mutableSetOf<Int>() }
            for (e in ICO_EDGES) {
                adjacent[e[0]].add(e[1])
                adjacent[e[1]].add(e[0])
            }
            for (i in ICO_VERTS.indices) {
                for (j in adjacent[i]) {
                    if (j <= i) continue
                    for (k in adjacent[j]) {
                        if (k <= j || k !in adjacent[i]) continue
                        val a = ICO_VERTS[i]
                        val b = ICO_VERTS[j]
                        val c = ICO_VERTS[k]
                        val ux = b[0] - a[0]
                        val uy = b[1] - a[1]
                        val uz = b[2] - a[2]
                        val vx = c[0] - a[0]
                        val vy = c[1] - a[1]
                        val vz = c[2] - a[2]
                        var nx = uy * vz - uz * vy
                        var ny = uz * vx - ux * vz
                        var nz = ux * vy - uy * vx
                        val len = sqrt(nx * nx + ny * ny + nz * nz)
                        nx /= len
                        ny /= len
                        nz /= len
                        // Нормаль наружу: скалярное произведение с вершиной положительно.
                        if (nx * a[0] + ny * a[1] + nz * a[2] < 0.0) {
                            nx = -nx
                            ny = -ny
                            nz = -nz
                        }
                        add(doubleArrayOf(nx, ny, nz))
                    }
                }
            }
        }

    private val ICO_INRADIUS: Double =
        ICO_FACES.first().let { n ->
            // Все грани равноудалены от центра; берём расстояние до плоскости первой грани.
            ICO_VERTS.maxOf { v -> n[0] * v[0] + n[1] * v[1] + n[2] * v[2] }
        }
}

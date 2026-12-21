package com.potslab.potsy.core.designsystem.avatar

import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.os.Build
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asComposeRenderEffect

/**
 * AGSL-шейдер мягкого свечения облака частиц (docs/02 §3.2).
 * Применяется на Android 13+ (API 33, `RuntimeShader`/`createRuntimeShaderEffect`)
 * к слою Canvas; на API 26–32 используется полупрозрачный радиальный градиент-фолбэк.
 */
object AvatarShader {
    const val UNIFORM_CONTENT = "content"
    const val UNIFORM_RES_X = "resX"
    const val UNIFORM_RES_Y = "resY"
    const val UNIFORM_GLOW = "glow"
    const val UNIFORM_AUDIO = "audio"
    const val UNIFORM_TINT_R = "tintR"
    const val UNIFORM_TINT_G = "tintG"
    const val UNIFORM_TINT_B = "tintB"

    val AGSL: String =
        """
        uniform shader content;
        uniform float resX;
        uniform float resY;
        uniform float glow;
        uniform float audio;
        uniform float tintR;
        uniform float tintG;
        uniform float tintB;

        half4 main(float2 p) {
            half4 base = content.eval(p);
            if (glow <= 0.001) {
                return base;
            }
            float radius = resY * (0.22 + 0.06 * audio);
            half3 accum = half3(0.0);
            for (int i = 0; i < 12; i++) {
                float ang = float(i) * 0.5235988;
                float2 off = float2(cos(ang), sin(ang)) * (radius * 0.18);
                half4 s = content.eval(p + off);
                accum += s.rgb * s.a;
            }
            accum /= half(12.0);
            half3 tint = half3(half(tintR), half(tintG), half(tintB));
            half3 halo = tint * accum * half(0.55) * half(glow);
            half3 rgb = base.rgb * base.a + halo * (half(1.0) - base.a * half(0.6));
            half outA = clamp(base.a + dot(halo, half3(0.333)) * half(0.5), half(0.0), half(1.0));
            return half4(rgb, outA);
        }
        """.trimIndent()
}

/**
 * Обёртка над [RuntimeShader] + [RenderEffect] (API 33+). Возвращает null на
 * Android 10–12 и при любой ошибке компиляции шейдера — вызывающий код рисует
 * градиентный фолбэк.
 */
internal class AvatarGlowEffect private constructor(
    private val shader: RuntimeShader,
    val effect: androidx.compose.ui.graphics.RenderEffect,
) {
    fun update(width: Float, height: Float, glow: Float, audio: Float, tint: Color) {
        runCatching {
            shader.setFloatUniform(AvatarShader.UNIFORM_RES_X, width)
            shader.setFloatUniform(AvatarShader.UNIFORM_RES_Y, height)
            shader.setFloatUniform(AvatarShader.UNIFORM_GLOW, glow)
            shader.setFloatUniform(AvatarShader.UNIFORM_AUDIO, audio)
            shader.setFloatUniform(AvatarShader.UNIFORM_TINT_R, tint.red)
            shader.setFloatUniform(AvatarShader.UNIFORM_TINT_G, tint.green)
            shader.setFloatUniform(AvatarShader.UNIFORM_TINT_B, tint.blue)
        }
    }

    companion object {
        fun createOrNull(): AvatarGlowEffect? {
            // RuntimeShader и RenderEffect.createRuntimeShaderEffect появились в API 33.
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return null
            return runCatching {
                val shader = RuntimeShader(AvatarShader.AGSL)
                val effect =
                    RenderEffect.createRuntimeShaderEffect(shader, AvatarShader.UNIFORM_CONTENT)
                        .asComposeRenderEffect()
                AvatarGlowEffect(shader, effect)
            }.getOrNull()
        }
    }
}

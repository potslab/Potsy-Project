package com.potslab.potsy.core.designsystem.avatar

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class AvatarShaderTest {
    @Test
    fun agsl_declaresContentShaderAndUniforms() {
        val source = AvatarShader.AGSL
        assertThat(source).contains("uniform shader ${AvatarShader.UNIFORM_CONTENT};")
        assertThat(source).contains("half4 main(float2")
        assertThat(source).contains("content.eval(")
        for (uniform in
            listOf(
                AvatarShader.UNIFORM_RES_X,
                AvatarShader.UNIFORM_RES_Y,
                AvatarShader.UNIFORM_GLOW,
                AvatarShader.UNIFORM_AUDIO,
                AvatarShader.UNIFORM_TINT_R,
                AvatarShader.UNIFORM_TINT_G,
                AvatarShader.UNIFORM_TINT_B,
            )) {
            assertThat(source).contains("uniform float $uniform;")
        }
    }

    @Test
    fun agsl_glowZeroIsPassThrough() {
        assertThat(AvatarShader.AGSL).contains("if (glow <= 0.001)")
        assertThat(AvatarShader.AGSL).contains("return base;")
    }
}

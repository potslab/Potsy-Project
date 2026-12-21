package com.potslab.potsy.core.mock

import com.google.common.truth.Truth.assertThat
import com.potslab.potsy.core.mock.fixtures.MockFixtures
import com.potslab.potsy.core.mock.fixtures.VaultFixtures
import java.time.Instant
import java.time.ZoneOffset
import org.junit.Test

class VaultFixturesTest {

    @Test
    fun `frontmatter updated matches updatedAt in fixture timezone`() {
        VaultFixtures.documents.forEach { doc ->
            val expected =
                Instant.ofEpochMilli(doc.updatedAt)
                    .atOffset(ZoneOffset.ofTotalSeconds(MockFixtures.TZ_OFFSET_MIN * 60))
                    .toLocalDate()
                    .toString()
            assertThat(doc.frontmatter["updated"]).isEqualTo(expected)
            assertThat(doc.content).contains("updated: $expected")
        }
    }

    @Test
    fun `yesterday note carries 2026-12-20 in frontmatter`() {
        val banner = VaultFixtures.documents.first { it.title == "Баннер Potsy" }
        assertThat(banner.frontmatter["updated"]).isEqualTo(MockFixtures.YESTERDAY)
    }
}

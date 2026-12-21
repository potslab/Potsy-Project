package com.potslab.potsy.core.database

import com.google.common.truth.Truth.assertThat
import java.sql.Connection
import java.sql.DriverManager
import org.junit.After
import org.junit.Before
import org.junit.Test

/**
 * Проверка FTS5 SQL (CREATE VIRTUAL TABLE ... USING fts5, MATCH, snippet, bm25)
 * на «настоящем» SQLite через sqlite-jdbc: встроенный в Robolectric SQLite
 * собран без модуля FTS5, а на устройстве тот же SQL исполняет bundled SQLite
 * приложения (сквозной путь покрыт `FtsIndexInstrumentedTest`).
 */
class JdbcFts5Test {

    private lateinit var connection: Connection

    @Before
    fun setUp() {
        connection = DriverManager.getConnection("jdbc:sqlite::memory:")
        connection.createStatement().use { st ->
            st.execute(Fts5Callback.CREATE_TRANSCRIPT_FTS)
            st.execute(Fts5Callback.CREATE_VAULT_FTS)
        }
    }

    @After
    fun tearDown() {
        connection.close()
    }

    @Test
    fun `fts5 tables are created as virtual fts5`() {
        val sqls = mutableListOf<String>()
        connection
            .createStatement()
            .executeQuery(
                "SELECT sql FROM sqlite_master WHERE type='table' AND name IN ('transcript_fts','vault_fts')"
            )
            .use { rs -> while (rs.next()) sqls += rs.getString(1) }
        assertThat(sqls).hasSize(2)
        sqls.forEach { assertThat(it).contains("fts5") }
    }

    @Test
    fun `transcript fts5 search finds russian words and returns snippet`() {
        connection.prepareStatement(FtsIndex.INSERT_TRANSCRIPT_SQL).use { ps ->
            ps.setString(1, "seg_1")
            ps.setString(2, "rec_1")
            ps.setString(3, "Алексей")
            ps.setString(4, "Закажи столик на вечер в Пряном")
            ps.executeUpdate()
            ps.setString(1, "seg_2")
            ps.setString(2, "rec_1")
            ps.setString(3, "Агент")
            ps.setString(4, "Курьер уточняет время доставки")
            ps.executeUpdate()
        }
        val match = FtsIndex.toFtsMatchQuery("столик")!!
        assertThat(match).isEqualTo("\"столик\"*")
        connection.prepareStatement(FtsIndex.TRANSCRIPT_SEARCH_SQL).use { ps ->
            ps.setString(1, match)
            ps.setString(2, "10")
            ps.executeQuery().use { rs ->
                assertThat(rs.next()).isTrue()
                assertThat(rs.getString("id")).isEqualTo("seg_1")
                assertThat(rs.getString("parent_id")).isEqualTo("rec_1")
                assertThat(rs.getString("title")).isEqualTo("Алексей")
                assertThat(rs.getString("snippet")).contains("[столик]")
                assertThat(rs.getFloat("rank")).isLessThan(0f)
                assertThat(rs.next()).isFalse()
            }
        }
    }

    @Test
    fun `vault fts5 search indexes title and content with bm25 ranking`() {
        connection.prepareStatement(FtsIndex.INSERT_VAULT_SQL).use { ps ->
            ps.setString(1, "Meetings/2026-12-21.md")
            ps.setString(2, "Встреча по продукту")
            ps.setString(3, "Обсудили баннер Potsy и график релизов")
            ps.executeUpdate()
            ps.setString(1, "Ideas/Идея.md")
            ps.setString(2, "Идея голосового секретаря")
            ps.setString(3, "Автоприём звонков и запись саммари")
            ps.executeUpdate()
        }
        connection.prepareStatement(FtsIndex.VAULT_SEARCH_SQL).use { ps ->
            ps.setString(1, FtsIndex.toFtsMatchQuery("баннер")!!)
            ps.setString(2, "10")
            ps.executeQuery().use { rs ->
                assertThat(rs.next()).isTrue()
                assertThat(rs.getString("id")).isEqualTo("Meetings/2026-12-21.md")
                assertThat(rs.getString("parent_id")).isEqualTo("Meetings/2026-12-21.md")
                assertThat(rs.getString("snippet")).contains("[баннер]")
                assertThat(rs.getFloat("rank")).isLessThan(0f)
                assertThat(rs.next()).isFalse()
            }
        }
        // Удаление из индекса
        connection.prepareStatement(FtsIndex.DELETE_VAULT_SQL).use { ps ->
            ps.setString(1, "Meetings/2026-12-21.md")
            ps.executeUpdate()
        }
        connection.prepareStatement(FtsIndex.VAULT_SEARCH_SQL).use { ps ->
            ps.setString(1, FtsIndex.toFtsMatchQuery("баннер")!!)
            ps.setString(2, "10")
            ps.executeQuery().use { rs -> assertThat(rs.next()).isFalse() }
        }
        // Многословный запрос — AND по токенам
        connection.prepareStatement(FtsIndex.VAULT_SEARCH_SQL).use { ps ->
            ps.setString(1, FtsIndex.toFtsMatchQuery("голосового секретаря")!!)
            ps.setString(2, "10")
            ps.executeQuery().use { rs ->
                assertThat(rs.next()).isTrue()
                assertThat(rs.getString("id")).isEqualTo("Ideas/Идея.md")
            }
        }
    }
}

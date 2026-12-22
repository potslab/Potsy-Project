package com.potslab.potsy.prod

import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import com.potslab.potsy.core.common.FixedClockProvider
import com.potslab.potsy.core.database.PotsyDatabase
import com.potslab.potsy.core.database.entity.ToolCallEntity
import com.potslab.potsy.core.model.ChatRole
import com.potslab.potsy.core.model.ToolCallStatus
import com.potslab.potsy.core.model.TurnStatus
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ProdAgentRepositoryTest {

    private lateinit var db: PotsyDatabase
    private val clock = FixedClockProvider(1_000_000L)
    private val dispatchers = UnconfinedDispatchers()

    @Before
    fun setUp() {
        db = PotsyDatabase.inMemory(ApplicationProvider.getApplicationContext())
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun newRepo(): ProdAgentRepository =
        ProdAgentRepository(db.chatMessageDao(), db.toolCallDao(), clock, dispatchers)

    @Test
    fun `messages turns and traces round trip through room`() = runBlocking {
        val repo = newRepo()
        val message = repo.appendUserMessage("Привет, Potsy", "turn_1")
        assertThat(message.role).isEqualTo(ChatRole.USER)
        assertThat(message.text).isEqualTo("Привет, Potsy")
        assertThat(message.turnId).isEqualTo("turn_1")

        val messages = repo.messages.first { it.isNotEmpty() }
        assertThat(messages).hasSize(1)
        assertThat(messages.single().text).isEqualTo("Привет, Potsy")
        val turns = repo.turns.awaitValue { it.isNotEmpty() }
        assertThat(turns.single().id).isEqualTo("turn_1")
        assertThat(turns.single().userText).isEqualTo("Привет, Potsy")
        assertThat(turns.single().status).isEqualTo(TurnStatus.RUNNING)

        db.toolCallDao().upsert(
            ToolCallEntity(
                id = "tr_1",
                turnId = "turn_1",
                name = "vault_search",
                argumentsJson = """{"query":"столик"}""",
                status = ToolCallStatus.SUCCEEDED.name,
                resultJson = """{"hits":2}""",
                startedAt = 1_000L,
                durationMs = 42L,
            )
        )
        val traces = repo.traces.awaitValue { it.isNotEmpty() }
        assertThat(traces.single().id).isEqualTo("tr_1")
        assertThat(traces.single().name).isEqualTo("vault_search")
        assertThat(traces.single().status).isEqualTo(ToolCallStatus.SUCCEEDED)
        assertThat(traces.single().durationMs).isEqualTo(42L)

        // Новый экземпляр репозитория (имитация перезапуска) видит те же данные в Room.
        val restarted = newRepo()
        assertThat(restarted.messages.first { it.isNotEmpty() }.single().text).isEqualTo("Привет, Potsy")
        assertThat(restarted.turns.first { it.isNotEmpty() }.single().id).isEqualTo("turn_1")
        assertThat(restarted.traces.first { it.isNotEmpty() }.single().name).isEqualTo("vault_search")
    }

    @Test
    fun `identical user messages in same window are stored separately`() = runBlocking {
        val repo = newRepo()
        val first = repo.appendUserMessage("Привет", "turn_a")
        val second = repo.appendUserMessage("Привет", "turn_b")
        assertThat(first.id).isNotEqualTo(second.id)
        val messages = repo.messages.awaitValue { it.size == 2 }
        assertThat(messages.map { it.text }).containsExactly("Привет", "Привет")
        assertThat(messages.map { it.turnId }).containsExactly("turn_a", "turn_b")
        val turns = repo.turns.awaitValue { it.size == 2 }
        assertThat(turns.map { it.id }).containsExactly("turn_a", "turn_b")
        Unit
    }

    @Test
    fun `clearHistory wipes messages turns and traces`() = runBlocking {
        val repo = newRepo()
        repo.appendUserMessage("Задача", "turn_2")
        db.toolCallDao().upsert(ToolCallEntity("tr_2", "turn_2", "tool", startedAt = 5L))
        repo.messages.first { it.isNotEmpty() }
        repo.turns.first { it.isNotEmpty() }
        repo.traces.first { it.isNotEmpty() }

        repo.clearHistory()
        assertThat(repo.messages.awaitValue { it.isEmpty() }).isEmpty()
        assertThat(repo.turns.awaitValue { it.isEmpty() }).isEmpty()
        assertThat(repo.traces.awaitValue { it.isEmpty() }).isEmpty()
        assertThat(db.chatMessageDao().count()).isEqualTo(0)
        assertThat(db.toolCallDao().count()).isEqualTo(0)
    }
}

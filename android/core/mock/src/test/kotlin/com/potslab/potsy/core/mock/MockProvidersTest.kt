package com.potslab.potsy.core.mock

import com.google.common.truth.Truth.assertThat
import com.potslab.potsy.core.mock.providers.MockLlmProvider
import com.potslab.potsy.core.model.AgentSource
import com.potslab.potsy.core.model.ChatMessage
import com.potslab.potsy.core.model.ChatRole
import com.potslab.potsy.core.model.LlmProviderConfig
import com.potslab.potsy.core.model.LlmStreamEvent
import com.potslab.potsy.core.model.RoutingProfile
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.Test

class MockProvidersTest {

    private val llm = MockLlmProvider()

    private fun doneEvent(events: List<LlmStreamEvent>): LlmStreamEvent.Done =
        events.filterIsInstance<LlmStreamEvent.Done>().single()

    private val userMessage = listOf(ChatMessage("m1", ChatRole.USER, "Привет", 1))

    @Test
    fun `done event reports local source in air gap and for on-device model`() =
        runTest {
            val airGap =
                llm.streamChat(
                    messages = userMessage,
                    tools = emptyList(),
                    config = LlmProviderConfig(
                        providerId = "openrouter",
                        baseUrl = "https://openrouter.ai/api/v1",
                        routingProfile = RoutingProfile.AIR_GAP,
                    ),
                ).toList()
            assertThat(doneEvent(airGap).source).isEqualTo(AgentSource.LOCAL)

            val onDevice =
                llm.streamChat(
                    messages = userMessage,
                    tools = emptyList(),
                    config = LlmProviderConfig(
                        providerId = "litert",
                        model = "qwen3-1.7b",
                        baseUrl = "",
                        routingProfile = RoutingProfile.HYBRID,
                    ),
                ).toList()
            assertThat(doneEvent(onDevice).source).isEqualTo(AgentSource.LOCAL)
        }

    @Test
    fun `done event reports cloud source when routing to remote provider`() =
        runTest {
            val cloud =
                llm.streamChat(
                    messages = userMessage,
                    tools = emptyList(),
                    config = LlmProviderConfig(
                        providerId = "openrouter",
                        providerName = "OpenRouter",
                        baseUrl = "https://openrouter.ai/api/v1",
                        model = "openai/gpt-4o-mini",
                        routingProfile = RoutingProfile.LOCAL_CLOUD,
                    ),
                ).toList()
            assertThat(doneEvent(cloud).source).isEqualTo(AgentSource.CLOUD)
        }
}

package com.potslab.potsy.core.engine.openai

import com.google.common.truth.Truth.assertThat
import com.potslab.potsy.core.model.AgentSource
import com.potslab.potsy.core.model.ChatMessage
import com.potslab.potsy.core.model.ChatRole
import com.potslab.potsy.core.model.LlmStreamEvent
import com.potslab.potsy.core.model.PermissionLevel
import com.potslab.potsy.core.model.ToolCategory
import com.potslab.potsy.core.model.ToolDefinition
import java.net.InetAddress
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.double
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Call
import okhttp3.Dns
import okhttp3.EventListener
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Before
import org.junit.Test

class OpenAiLlmProviderTest {
    private lateinit var server: MockWebServer

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun sseBody(vararg events: String): String =
        events.joinToString("") { "data: $it\n\n" }

    private fun sseResponse(body: String): MockResponse =
        MockResponse()
            .setResponseCode(200)
            .setHeader("Content-Type", "text/event-stream; charset=utf-8")
            .setBody(body)

    private fun userMessage(text: String): ChatMessage =
        ChatMessage(id = "m1", role = ChatRole.USER, text = text, timestamp = 1L)

    @Test
    fun `streams sse tokens usage and done with request schema`() = runBlocking {
        server.enqueue(
            sseResponse(
                sseBody(
                    """{"choices":[{"delta":{"content":"При"}}]}""",
                    """{"choices":[{"delta":{"content":"вет"}}]}""",
                    """{"choices":[{"delta":{},"finish_reason":"stop"}]}""",
                    """{"choices":[],"usage":{"total_tokens":42}}""",
                    "[DONE]",
                )
            )
        )
        val env = TestEnv(server)
        val provider = OpenAiLlmProvider(env.client, env.redactor, env.clock)
        val tools = listOf(
            ToolDefinition(
                name = "get_weather",
                description = "Погода в городе",
                category = ToolCategory.WEB,
                permission = PermissionLevel.ASK,
                parametersJsonSchema = """{"type":"object","properties":{"city":{"type":"string"}}}""",
            )
        )
        val messages = listOf(
            ChatMessage(id = "s", role = ChatRole.SYSTEM, text = "Ты ассистент", timestamp = 0L),
            userMessage("Привет"),
            ChatMessage(id = "t", role = ChatRole.TOOL, text = """{"result":"ok"}""", timestamp = 2L, turnId = "call_9"),
        )
        val config = env.llmConfig(headers = mapOf("X-Trace" to "abc"), temperature = 0.4f, maxTokens = 256)

        val events = provider.streamChat(messages, tools, config).toList()

        assertThat(events).containsExactly(
            LlmStreamEvent.Token("При"),
            LlmStreamEvent.Token("вет"),
            LlmStreamEvent.Done("Привет", AgentSource.CLOUD, 42),
        ).inOrder()

        val request = server.takeRequest()
        assertThat(request.method).isEqualTo("POST")
        assertThat(request.path).isEqualTo("/v1/chat/completions")
        assertThat(request.getHeader("Authorization")).isEqualTo("Bearer $TEST_API_KEY")
        assertThat(request.getHeader("X-Trace")).isEqualTo("abc")
        val body = openAiJson.parseToJsonElement(request.body.readUtf8()).jsonObject
        assertThat(body.getValue("model").jsonPrimitive.content).isEqualTo("gpt-4o-mini")
        assertThat(body.getValue("stream").jsonPrimitive.boolean).isTrue()
        assertThat(body.getValue("temperature").jsonPrimitive.double).isEqualTo(0.4)
        assertThat(body.getValue("max_tokens").jsonPrimitive.int).isEqualTo(256)
        val requestMessages = body.getValue("messages").jsonArray
        assertThat(requestMessages).hasSize(3)
        assertThat(requestMessages[0].jsonObject.getValue("role").jsonPrimitive.content).isEqualTo("system")
        assertThat(requestMessages[1].jsonObject.getValue("content").jsonPrimitive.content).isEqualTo("Привет")
        val toolMessage = requestMessages[2].jsonObject
        assertThat(toolMessage.getValue("role").jsonPrimitive.content).isEqualTo("tool")
        assertThat(toolMessage.getValue("tool_call_id").jsonPrimitive.content).isEqualTo("call_9")
        assertThat(toolMessage.getValue("content").jsonPrimitive.content).isEqualTo("""{"result":"ok"}""")
        val toolBody = body.getValue("tools").jsonArray.single().jsonObject
        assertThat(toolBody.getValue("type").jsonPrimitive.content).isEqualTo("function")
        val function = toolBody.getValue("function").jsonObject
        assertThat(function.getValue("name").jsonPrimitive.content).isEqualTo("get_weather")
        val properties = function.getValue("parameters").jsonObject.getValue("properties").jsonObject
        assertThat(properties.getValue("city").jsonObject.getValue("type").jsonPrimitive.content).isEqualTo("string")
    }

    @Test
    fun `aggregates streamed tool calls by index and generates missing id`() = runBlocking {
        server.enqueue(
            sseResponse(
                sseBody(
                    """{"choices":[{"delta":{"tool_calls":[{"index":0,"id":"call_abc","function":{"name":"get_weather","arguments":"{\"city\":"}}]}}]}""",
                    """{"choices":[{"delta":{"tool_calls":[{"index":1,"function":{"name":"search","arguments":"{\"q\":\"x\"}"}}]}}]}""",
                    """{"choices":[{"delta":{"tool_calls":[{"index":0,"function":{"arguments":"\"Москва\"}"}}]}}]}""",
                    """{"choices":[{"delta":{},"finish_reason":"tool_calls"}]}""",
                    "[DONE]",
                )
            )
        )
        val env = TestEnv(server)
        val provider = OpenAiLlmProvider(env.client, env.redactor, env.clock)

        val events = provider.streamChat(listOf(userMessage("Погода")), emptyList(), env.llmConfig()).toList()

        assertThat(events).containsExactly(
            LlmStreamEvent.ToolCallRequest("call_abc", "get_weather", """{"city":"Москва"}"""),
            LlmStreamEvent.ToolCallRequest("call_2", "search", """{"q":"x"}"""),
            LlmStreamEvent.Done("", AgentSource.CLOUD, 0),
        ).inOrder()
    }

    @Test
    fun `supports non-stream json response`() = runBlocking {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "application/json")
                .setBody(
                    """{"choices":[{"message":{"role":"assistant","content":"Привет из JSON"},"finish_reason":"stop"}],"usage":{"total_tokens":7}}"""
                )
        )
        val env = TestEnv(server)
        val provider = OpenAiLlmProvider(env.client, env.redactor, env.clock)

        val events = provider.streamChat(listOf(userMessage("hi")), emptyList(), env.llmConfig()).toList()

        assertThat(events).containsExactly(
            LlmStreamEvent.Token("Привет из JSON"),
            LlmStreamEvent.Done("Привет из JSON", AgentSource.CLOUD, 7),
        ).inOrder()
    }

    @Test
    fun `http 401 error is emitted without api key`() = runBlocking {
        server.enqueue(
            MockResponse()
                .setResponseCode(401)
                .setBody("""{"error":{"message":"Incorrect API key provided: $TEST_API_KEY"}}""")
        )
        val env = TestEnv(server)
        val provider = OpenAiLlmProvider(env.client, env.redactor, env.clock)

        val events = provider.streamChat(listOf(userMessage("hi")), emptyList(), env.llmConfig()).toList()

        assertThat(events).hasSize(1)
        val error = events.single() as LlmStreamEvent.Error
        assertThat(error.message).contains("HTTP 401")
        assertThat(error.message).contains("[REDACTED]")
        assertThat(error.message).doesNotContain(TEST_API_KEY)
    }

    @Test
    fun `http 500 error is emitted`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(500).setBody("upstream failure"))
        val env = TestEnv(server)
        val provider = OpenAiLlmProvider(env.client, env.redactor, env.clock)

        val events = provider.streamChat(listOf(userMessage("hi")), emptyList(), env.llmConfig()).toList()

        val error = events.filterIsInstance<LlmStreamEvent.Error>().single()
        assertThat(error.message).contains("HTTP 500")
        assertThat(error.message).doesNotContain(TEST_API_KEY)
    }

    @Test
    fun `invalid json emits error and keeps partial tokens`() = runBlocking {
        server.enqueue(
            sseResponse(
                sseBody(
                    """{"choices":[{"delta":{"content":"ok"}}]}""",
                    "{broken",
                )
            )
        )
        val env = TestEnv(server)
        val provider = OpenAiLlmProvider(env.client, env.redactor, env.clock)

        val events = provider.streamChat(listOf(userMessage("hi")), emptyList(), env.llmConfig()).toList()

        assertThat(events).hasSize(2)
        assertThat(events[0]).isEqualTo(LlmStreamEvent.Token("ok"))
        val error = events[1] as LlmStreamEvent.Error
        assertThat(error.message).contains("Некорректный JSON")
    }

    @Test
    fun `abrupt disconnect emits error`() = runBlocking {
        val longBody = sseBody("""{"choices":[{"delta":{"content":"A"}}]}""").repeat(200)
        server.enqueue(sseResponse(longBody).setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY))
        val env = TestEnv(server)
        val provider = OpenAiLlmProvider(env.client, env.redactor, env.clock)

        val events = provider.streamChat(listOf(userMessage("hi")), emptyList(), env.llmConfig()).toList()

        assertThat(events.filterIsInstance<LlmStreamEvent.Error>()).isNotEmpty()
        assertThat(events.filterIsInstance<LlmStreamEvent.Done>()).isEmpty()
    }

    @Test
    fun `timeout emits timeout error`() = runBlocking {
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
        val env = TestEnv(server)
        val provider = OpenAiLlmProvider(env.client, env.redactor, env.clock)

        val events = provider.streamChat(
            listOf(userMessage("hi")),
            emptyList(),
            env.llmConfig(timeoutSec = 1),
        ).toList()

        val error = events.filterIsInstance<LlmStreamEvent.Error>().single()
        assertThat(error.message).contains("Таймаут")
    }

    @Test
    fun `coroutine cancellation cancels http call`() = runBlocking {
        val canceled = AtomicBoolean(false)
        val listener = object : EventListener() {
            override fun canceled(call: Call) {
                canceled.set(true)
            }
        }
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
        val env = TestEnv(server, eventListener = listener, timeoutSec = 30)
        val provider = OpenAiLlmProvider(env.client, env.redactor, env.clock)
        val job = launch {
            provider.streamChat(listOf(userMessage("hi")), emptyList(), env.llmConfig()).collect { }
        }
        delay(250)
        job.cancel()
        withTimeoutOrNull(3_000) {
            while (!canceled.get()) delay(20)
        }
        assertThat(canceled.get()).isTrue()
    }

    @Test
    fun `listModels returns data ids in order`() = runBlocking {
        server.enqueue(
            MockResponse().setResponseCode(200)
                .setBody("""{"data":[{"id":"gpt-4o-mini"},{"id":"gpt-4o"},{"id":"o4-mini"}]}""")
        )
        val env = TestEnv(server)
        val provider = OpenAiLlmProvider(env.client, env.redactor, env.clock)

        val models = provider.listModels(env.llmConfig())

        assertThat(models).containsExactly("gpt-4o-mini", "gpt-4o", "o4-mini").inOrder()
        val request = server.takeRequest()
        assertThat(request.method).isEqualTo("GET")
        assertThat(request.path).isEqualTo("/v1/models")
    }

    @Test
    fun `testConnection reports success with latency and models count`() = runBlocking {
        server.enqueue(
            MockResponse().setResponseCode(200).setBody("""{"data":[{"id":"a"},{"id":"b"}]}""")
        )
        val env = TestEnv(server)
        val provider = OpenAiLlmProvider(env.client, env.redactor, env.clock)

        val result = provider.testConnection(env.llmConfig())

        assertThat(result.ok).isTrue()
        assertThat(result.modelsFound).isEqualTo(2)
        assertThat(result.latencyMs).isAtLeast(0)
        assertThat(result.message).contains("OpenAI Test")
        assertThat(result.message).contains(env.baseUrl.trimEnd('/'))
    }

    @Test
    fun `testConnection reports failure without key`() = runBlocking {
        server.enqueue(
            MockResponse().setResponseCode(503).setBody("""{"error":"provider down: $TEST_API_KEY"}""")
        )
        val env = TestEnv(server)
        val provider = OpenAiLlmProvider(env.client, env.redactor, env.clock)

        val result = provider.testConnection(env.llmConfig())

        assertThat(result.ok).isFalse()
        assertThat(result.modelsFound).isEqualTo(0)
        assertThat(result.message).contains("503")
        assertThat(result.message).doesNotContain(TEST_API_KEY)
    }

    @Test
    fun `testConnection blocked by air gap makes zero requests`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"data":[{"id":"a"}]}"""))
        val dns = object : Dns {
            override fun lookup(hostname: String): List<InetAddress> =
                if (hostname == "api.openai.com") listOf(InetAddress.getByName("127.0.0.1")) else Dns.SYSTEM.lookup(hostname)
        }
        val store = InMemoryAiProviderConfigStore(initialAirGapEnabled = true)
        val env = TestEnv(server, store = store, dns = dns)
        val external = server.url("/v1").newBuilder().host("api.openai.com").build().toString()
        val provider = OpenAiLlmProvider(env.client, env.redactor, env.clock)

        val result = provider.testConnection(env.llmConfig(baseUrl = external))

        assertThat(result.ok).isFalse()
        assertThat(result.message).contains("Air-Gap")
        assertThat(server.requestCount).isEqualTo(0)
        assertThat(env.sink.records.single().blocked).isTrue()
    }

    @Test
    fun `streamChat blocked by air gap emits error and zero requests`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(200).setBody(sseBody("[DONE]")))
        val store = InMemoryAiProviderConfigStore(initialAirGapEnabled = true)
        val env = TestEnv(server, store = store)
        val external = server.url("/v1").newBuilder().host("api.openai.com").build().toString()
        val provider = OpenAiLlmProvider(env.client, env.redactor, env.clock)

        val events = provider.streamChat(listOf(userMessage("hi")), emptyList(), env.llmConfig(baseUrl = external)).toList()

        val error = events.filterIsInstance<LlmStreamEvent.Error>().single()
        assertThat(error.message).contains("Air-Gap")
        assertThat(server.requestCount).isEqualTo(0)
        assertThat(env.sink.records.single().blocked).isTrue()
    }

    @Test
    fun `blank base url fails without network`() = runBlocking {
        val env = TestEnv(server)
        val provider = OpenAiLlmProvider(env.client, env.redactor, env.clock)
        val events = provider.streamChat(listOf(userMessage("hi")), emptyList(), env.llmConfig(baseUrl = "")).toList()
        assertThat((events.single() as LlmStreamEvent.Error).message).contains("не настроен")
        val result = provider.testConnection(env.llmConfig(baseUrl = ""))
        assertThat(result.ok).isFalse()
        assertThat(result.message).contains("не настроен")
        assertThat(server.requestCount).isEqualTo(0)
    }

    @Test
    fun `request body omits tools when empty`() = runBlocking {
        server.enqueue(sseResponse(sseBody("[DONE]")))
        val env = TestEnv(server)
        val provider = OpenAiLlmProvider(env.client, env.redactor, env.clock)
        provider.streamChat(listOf(userMessage("hi")), emptyList(), env.llmConfig()).toList()
        val body = openAiJson.parseToJsonElement(server.takeRequest().body.readUtf8()).jsonObject as JsonObject
        assertThat(body.containsKey("tools")).isFalse()
    }
}

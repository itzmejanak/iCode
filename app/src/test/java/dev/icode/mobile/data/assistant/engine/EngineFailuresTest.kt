package dev.icode.mobile.data.assistant.engine

import dev.icode.mobile.data.assistant.AssistantConnection
import dev.icode.mobile.domain.AssistantProviderKind
import dev.icode.mobile.domain.AssistantRetryKind
import kotlinx.serialization.SerializationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EngineFailuresTest {
    private val nvidia = AssistantConnection(AssistantProviderKind.OpenAICompatible, "https://integrate.api.nvidia.com/v1", null)
    private val deepSeek = AssistantConnection(AssistantProviderKind.DeepSeek, null, "sk-ds")

    private fun refusal(status: Int, body: String) = EngineHttpException("OpenAI", status, body)
    private fun said(status: Int, body: String, model: String? = "mercury-3") = EngineFailures.explain(refusal(status, body), nvidia, model).message

    private val noPictures = """[{"type":"value_error","loc":["body"],"msg":"Value error, Image inputs are not supported for this model"}]"""

    @Test fun `picture refusal is explained and recognized for fallback`() {
        assertEquals("“mercury-3” does not see pictures — turn off Reads Images for it in the provider's settings", said(400, noPictures))
        assertTrue(EngineFailures.refusesPictures(RuntimeException("wrapped", refusal(400, noPictures))))
        assertFalse(EngineFailures.refusesPictures(refusal(400, """{"error":{"message":"maximum context length is 8192 tokens"}}""")))
        assertFalse(EngineFailures.refusesPictures(refusal(500, noPictures)))
    }

    @Test fun `http refusals produce actionable plain-English messages`() {
        assertEquals(
            "integrate.api.nvidia.com does not serve “deepseek-ai/deepseek-coder” for chat — it may be listed and still not answer: choose another model",
            said(404, """{"status":404,"title":"Not Found","detail":"Function not found"}""", "deepseek-ai/deepseek-coder"),
        )
        assertEquals("The provider's account has no credit left for this — add some with the provider", said(402, "{}"))
        assertEquals("The provider's account has no credit left for this — add some with the provider", said(429, """{"error":{"code":"insufficient_quota"}}"""))
        assertEquals("“mercury-3” cannot call tools, which the assistant needs — choose another model", said(400, """{"error":{"message":"This model does not support tools"}}"""))
        assertEquals("integrate.api.nvidia.com had a problem on its side (503) — try again shortly", said(503, "<html>Service Unavailable</html>"))
        assertEquals("integrate.api.nvidia.com took too long to answer — try again", said(504, ""))
        assertEquals("This request is larger than the provider takes — remove a file, or compact the chat", said(413, ""))
        assertEquals(
            "integrate.api.nvidia.com takes no reasoning effort for “mercury-3” — choose Auto for its reasoning in the model picker",
            said(400, """{"error":{"message":"Unrecognized request argument supplied: reasoning_effort"}}"""),
        )
        assertEquals(
            "api.deepseek.com did not answer as its API does — try again shortly",
            EngineFailures.explain(refusal(200, "<html></html>"), deepSeek, "deepseek-chat").message,
        )
    }

    @Test fun `retryKind and retryAfterMillis classify transient errors accurately`() {
        assertEquals(AssistantRetryKind.RateLimited, EngineFailures.retryKind(refusal(429, """{"error":{"message":"Rate limit exceeded, retry after 4s"}}""")))
        assertEquals(4_000L, EngineFailures.retryAfterMillis(refusal(429, """{"error":{"message":"Rate limit exceeded, retry after 4s"}}""")))
        assertEquals(AssistantRetryKind.Overloaded, EngineFailures.retryKind(refusal(503, """{"error":{"message":"Server temporarily overloaded"}}""")))
        assertEquals(AssistantRetryKind.Server, EngineFailures.retryKind(refusal(502, "bad gateway")))
        assertEquals(AssistantRetryKind.Connection, EngineFailures.retryKind(IncompleteStreamException("closed")))
        assertNull(EngineFailures.retryKind(SerializationException("bad")))
        assertNull(EngineFailures.retryKind(EngineHttpException("OpenAI", null, cause = SerializationException("bad"))))
        assertNull(EngineFailures.retryKind(refusal(401, "invalid key")))
    }

    @Test fun `cut-short and filtered finish reasons match all providers`() {
        assertTrue(listOf("length", "max_tokens", "max_output_tokens", "MAX_TOKENS").all(EngineFailures::cutShortReason))
        assertFalse(listOf("stop", "tool_calls", "end_turn", "STOP", null).any(EngineFailures::cutShortReason))
        assertTrue(listOf("content_filter", "refusal", "SAFETY", "RECITATION", "BLOCKLIST", "PROHIBITED_CONTENT", "SPII", "IMAGE_SAFETY").all(EngineFailures::filteredReason))
        assertFalse(listOf("stop", "length", "error", null).any(EngineFailures::filteredReason))
    }
}

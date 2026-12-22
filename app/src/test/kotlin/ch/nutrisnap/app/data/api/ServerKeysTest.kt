package ch.nutrisnap.app.data.api

import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class ServerKeysTest {
    private val base = "https://x.supabase.co"
    private fun rewrite(r: Request) = ServerKeys.rewrite(r, base, "anon") { "sitzung" }

    @Test
    fun `placeholder key is routed through the server`() {
        val r = rewrite(
            Request.Builder().url("https://api.groq.com/openai/v1/chat/completions")
                .header("Authorization", "Bearer ${ServerKeys.VIA_SERVER}").build()
        )
        assertEquals("$base/functions/v1/ai-proxy/groq/openai/v1/chat/completions", r.url.toString())
        assertEquals("Bearer sitzung", r.header("Authorization"))
        assertEquals("anon", r.header("apikey"))
    }

    @Test
    fun `gemini path keeps its colon and loses the placeholder`() {
        val query = rewrite(
            Request.Builder()
                .url("https://generativelanguage.googleapis.com/v1beta/models/gemini-x:generateContent?key=${ServerKeys.VIA_SERVER}")
                .build()
        )
        assertEquals("$base/functions/v1/ai-proxy/gemini/v1beta/models/gemini-x:generateContent", query.url.toString().removeSuffix("?"))
        val header = rewrite(
            Request.Builder().url("https://generativelanguage.googleapis.com/v1beta/models/gemini-x:generateContent")
                .header("x-goog-api-key", ServerKeys.VIA_SERVER).build()
        )
        assertNull(header.header("x-goog-api-key"))
    }

    @Test
    fun `cloudflare model name stays readable`() {
        val r = rewrite(
            Request.Builder()
                .url("https://api.cloudflare.com/client/v4/accounts/via-server/ai/run/@cf/black-forest-labs/flux-1-schnell")
                .header("Authorization", "Bearer ${ServerKeys.VIA_SERVER}").build()
        )
        assertEquals(
            "/functions/v1/ai-proxy/cloudflare/client/v4/accounts/via-server/ai/run/@cf/black-forest-labs/flux-1-schnell",
            r.url.encodedPath
        )
    }

    @Test
    fun `real keys and other hosts are left alone`() {
        val direct = Request.Builder().url("https://api.groq.com/openai/v1/chat/completions")
            .header("Authorization", "Bearer eigener-key").build()
        assertSame(direct, rewrite(direct))
        val image = Request.Builder().url("https://example.com/bild.png").build()
        assertSame(image, rewrite(image))
    }
}

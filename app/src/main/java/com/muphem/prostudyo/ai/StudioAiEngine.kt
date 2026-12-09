package com.muphem.prostudyo.ai

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Bulut AI (Gemini 3.5 Flash Lite + otomatik yedek model + ağ yeniden denemesi)
 * ve %100 çevrimdışı Yerel AI motoru.
 */
object StudioAiEngine {

    val fallbackModels = listOf(
        "gemini-3.5-flash-lite",
        "gemini-2.5-flash-lite",
        "gemini-2.0-flash"
    )

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .build()

    suspend fun askCloudAi(
        apiKey: String,
        prompt: String,
        preferredModel: String = fallbackModels.first()
    ): Result<Pair<String, String>> = withContext(Dispatchers.IO) {
        val cleanKey = apiKey.trim()
        if (cleanKey.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("API anahtarı boş. Yerel AI çevrimdışı çalışır."))
        }

        val modelsToTry = buildList {
            add(preferredModel)
            fallbackModels.forEach { if (it != preferredModel) add(it) }
        }

        var lastError: Throwable = IllegalStateException("Bulut AI yanıt vermedi")
        for (model in modelsToTry) {
            val url = "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent"
            val payload = buildGeminiPayload(prompt)

            for (attempt in 1..2) {
                try {
                    val req = Request.Builder()
                        .url(url)
                        .addHeader("x-goog-api-key", cleanKey)
                        .addHeader("Content-Type", "application/json")
                        .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
                        .build()

                    var switchModel = false; client.newCall(req).execute().use { resp ->
                        val bodyStr = resp.body?.string().orEmpty()
                        if (resp.isSuccessful) {
                            val text = extractGeminiText(bodyStr)
                            if (text.isNotBlank()) {
                                return@withContext Result.success(Pair(model, text))
                            }
                        }
                        if (resp.code == 404 || resp.code == 400) {
                            lastError = IllegalStateException("Model $model uyumlu değil (${resp.code})")
                            switchModel = true
                        }
                        lastError = IllegalStateException("HTTP ${resp.code}")
                    }
                if (switchModel) break; } catch (e: Exception) {
                    lastError = e
                }
                delay(600L * attempt)
            }
        }
        Result.failure(lastError)
    }

    fun buildGeminiPayload(prompt: String): String {
        val textPart = JSONObject().put("text", prompt)
        val content = JSONObject().put("parts", JSONArray().put(textPart))
        return JSONObject().put("contents", JSONArray().put(content)).toString()
    }

    fun extractGeminiText(jsonBody: String): String {
        return runCatching {
            val root = JSONObject(jsonBody)
            val candidates = root.optJSONArray("candidates") ?: return ""
            if (candidates.length() == 0) return ""
            val content = candidates.getJSONObject(0).optJSONObject("content") ?: return ""
            val parts = content.optJSONArray("parts") ?: return ""
            if (parts.length() == 0) return ""
            parts.getJSONObject(0).optString("text", "").trim()
        }.getOrDefault("")
    }

    /**
     * İnternet ve API anahtarı olmadan çalışan Yerel AI üreticileri.
     */
    fun runLocalAi(mode: String, trackTitle: String, bpm: Int, key: String): String {
        val safeTitle = trackTitle.ifBlank { "Gece Kaydı" }
        return when (mode) {
            "SOZ_20" -> """
                [00:00.00] ($safeTitle • $bpm BPM • $key)
                [00:04.00] Sokak lambası titrer, gölgem uzar duvarda
                [00:08.50] Sözler hep derin, ritimler kafamda ağır
                [00:13.00] Nefesimi topladım, gece yine bana kalır
                [00:17.50] Bu satırlar mühürlü, susmaz içimdeki çağrı
            """.trimIndent()

            "SOZ_TAM" -> """
                [00:00.00] [Verse 1 - $safeTitle]
                [00:05.00] Beton duvarlar soğuk, gece yine aynı tempo
                [00:10.00] $bpm BPM nabızda, kulaklıkta net yankı
                [00:15.00] Kimse duymaz sandılar, her satırda izim var
                [00:20.00] [Nakarat]
                [00:24.00] Karanlıkta yürürüm ama kaybolmam asla
                [00:29.00] Sesim bu odadan taşar, yankılanır sokakta
            """.trimIndent()

            "STIL" -> "Turkish Melancholic Cloud Rap, Underground Boom-Bap, $bpm BPM, Key $key, crisp Turkish vocal diction, warm analog sub-bass, dusty vinyl drums, subtle dark pad, studio mix clarity."

            else -> "Duygusal Kimlik ($safeTitle): Karanlık atmosferik melankoli • $bpm BPM orta-ağır yürüyüş • $key minör gerilim • Önerilen EQ: Rap + hafif 35% Oda Yankısı."
        }
    }
}

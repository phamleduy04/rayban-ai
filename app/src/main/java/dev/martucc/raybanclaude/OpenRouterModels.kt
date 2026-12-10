package dev.martucc.raybanclaude

import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject

/** Il catalogo dei modelli OpenRouter, per scegliere un modello qualsiasi dalle impostazioni. */
object OpenRouterModels {
  data class Model(val id: String, val name: String, val vision: Boolean)

  // Solo modelli che sanno usare gli strumenti: senza, l'assistente non funziona.
  private const val URL = "https://openrouter.ai/api/v1/models?supported_parameters=tools"

  private val http = OkHttpClient.Builder().connectTimeout(10, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build()

  @Volatile private var cache: List<Model>? = null

  /** Scarica l'elenco una volta per avvio dell'app (e' pubblico, niente chiave). */
  suspend fun list(): List<Model> =
      cache
          ?: withContext(Dispatchers.IO) {
            http.newCall(Request.Builder().url(URL).build()).execute().use { res ->
              val body = res.body?.string().orEmpty()
              if (!res.isSuccessful) throw ChatApiException(res.code, body)
              parse(body).also { cache = it }
            }
          }

  fun parse(json: String): List<Model> {
    val data = JSONObject(json).optJSONArray("data") ?: return emptyList()
    return (0 until data.length()).mapNotNull { i ->
      val m = data.optJSONObject(i) ?: return@mapNotNull null
      // Le varianti ":batch" non rispondono in tempo reale.
      val id = m.optString("id").takeIf { it.isNotBlank() && !it.endsWith(":batch") } ?: return@mapNotNull null
      if (!m.optJSONArray("supported_parameters").has("tools")) return@mapNotNull null
      val inputs = m.optJSONObject("architecture")?.optJSONArray("input_modalities")
      Model(id, m.optString("name").ifBlank { id }, inputs.has("image"))
    }
  }

  /** Cerca per nome o ID; tutte le parole devono comparire. */
  fun filter(models: List<Model>, query: String): List<Model> {
    val words = query.lowercase().split(' ').filter { it.isNotBlank() }
    return models.filter { m -> words.all { it in m.id.lowercase() || it in m.name.lowercase() } }
  }

  private fun JSONArray?.has(value: String): Boolean = this != null && (0 until length()).any { optString(it) == value }
}

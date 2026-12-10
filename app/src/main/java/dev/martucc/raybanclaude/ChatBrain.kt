package dev.martucc.raybanclaude

import android.util.Log
import dev.martucc.raybanclaude.tools.AgentTool
import dev.martucc.raybanclaude.tools.Args
import dev.martucc.raybanclaude.tools.ToolOutput
import dev.martucc.raybanclaude.tools.fail
import java.io.IOException
import java.util.concurrent.TimeUnit
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

/** Errore HTTP da un server "chat completions" (OpenRouter, Ollama, LM Studio, llama.cpp, vLLM...). */
class ChatApiException(val status: Int, val body: String) : IOException("HTTP $status: ${body.take(300)}")

/** Il modello ha rifiutato di rispondere (finish_reason "content_filter"). */
class ChatRefusalException : Exception("refused")

/**
 * Client per l'API "chat completions" compatibile OpenAI. Serve sia OpenRouter (Claude nel cloud)
 * sia un server locale, per esempio Ollama sul PC di casa (http://192.168.1.10:11434/v1).
 *
 * Si adatta da solo, perche' i modelli sono molto diversi:
 * - se il modello non vede le immagini, la foto viene sostituita da una nota testuale;
 * - solo con i server locali ([Config.adaptive]): se il server rifiuta gli strumenti, riprova senza.
 */
class ChatBrain(
    private val config: () -> Config,
    /** Testo di stato "sto pensando" (dall'app; nei test una stringa fissa). */
    private val thinking: () -> String,
) {
  data class Config(
      /** Indirizzo base (fino a /v1). */
      val url: String,
      val model: String,
      /** Chiave facoltativa (Ollama non la chiede), mandata come Bearer. */
      val key: String?,
      /** Su un 4xx toglie anche gli strumenti e riprova: solo per i server locali. */
      val adaptive: Boolean = true,
      /** Strumenti eseguiti dal server (es. ricerca web di OpenRouter), aggiunti a quelli del telefono. */
      val serverTools: List<JSONObject> = emptyList(),
      /** Campi in piu' nella richiesta di un turno completo (es. "reasoning"). */
      val extra: Map<String, Any> = emptyMap(),
      val headers: Map<String, String> = emptyMap(),
      /** Nuovi tentativi su errori di rete, 408, 429 e 5xx. */
      val retries: Int = 0,
  )

  private val http =
      OkHttpClient.Builder()
          .connectTimeout(10, TimeUnit.SECONDS)
          // I modelli locali su hardware di casa possono metterci parecchio, soprattutto al primo
          // caricamento in memoria.
          .readTimeout(180, TimeUnit.SECONDS)
          .writeTimeout(60, TimeUnit.SECONDS)
          .build()

  private val history = mutableListOf<JSONObject>()

  /** Capacita' scoperte per l'endpoint+modello correnti. */
  private var capsFor: String? = null
  private var toolsOk = true
  private var visionOk = true

  val historySize: Int
    get() = history.size

  fun reset() = history.clear()

  private fun checkCaps(c: Config) {
    val id = "${c.url}|${c.model}"
    if (capsFor != id) {
      // Modello cambiato: la storia (foto, chiamate, ragionamento) era per l'altro, si riparte.
      if (capsFor != null) history.clear()
      capsFor = id
      toolsOk = true
      visionOk = true
    }
  }

  /** Un turno completo con strumenti. Restituisce null se servono troppi passaggi. */
  suspend fun ask(
      system: String,
      question: String,
      tools: List<AgentTool>,
      status: (String) -> Unit,
      maxSteps: Int,
  ): String? {
    // Una sola configurazione per tutto il turno, anche se le impostazioni cambiano nel frattempo.
    val c = config()
    checkCaps(c)
    if (history.size > MAX_HISTORY) history.clear()
    val turnStart = history.size
    history += JSONObject().put("role", "user").put("content", question)
    val byName = tools.associateBy { it.name }

    // Il turno bloccato sparisce dalla storia, cosi' la domanda dopo non lo rimanda.
    fun dropTurn() {
      while (history.size > turnStart) history.removeAt(history.size - 1)
    }

    repeat(maxSteps) {
      val choice =
          try {
            chat(c, system, if (toolsOk) tools else emptyList())
          } catch (e: ChatApiException) {
            // 403 = blocco (rifiuto, moderazione, guardrail): rifiuto riconosciuto o errore com'e'.
            if (e.status == 403) {
              dropTurn()
              if (isPolicyBlock(e.body)) throw ChatRefusalException()
            }
            throw e
          }
      if (choice.optString("finish_reason") == "content_filter") {
        dropTurn()
        throw ChatRefusalException()
      }
      val msg = choice.getJSONObject("message")
      val calls = msg.optJSONArray("tool_calls")?.takeIf { it.length() > 0 }
      // Rimando indietro il messaggio dell'assistente (chiamate e ragionamento inclusi).
      history += JSONObject().put("role", "assistant").apply {
        put("content", msg.content())
        if (calls != null) put("tool_calls", calls)
        msg.optJSONArray("reasoning_details")?.let { put("reasoning_details", it) }
      }
      if (calls == null) return cleanText(msg.content())

      val photos = mutableListOf<ByteArray>()
      for (i in 0 until calls.length()) {
        val call = calls.getJSONObject(i)
        val fn = call.optJSONObject("function") ?: continue
        val name = fn.optString("name")
        val callId = call.optString("id").ifEmpty { "call_$i" }
        val out = runTool(byName[name], name, fn.opt("arguments"), status)
        val text =
            when (out) {
              is ToolOutput.Text -> (if (out.error) "ERROR: " else "") + out.text.ifBlank { "Fatto." }
              is ToolOutput.Image -> {
                if (visionOk) photos += out.jpeg
                buildString {
                  append(if (visionOk) "Photo taken: it is attached in the next message." else NO_VISION_NOTE)
                  out.note?.let { append("\n").append(it) }
                }
              }
            }
        history += JSONObject().put("role", "tool").put("tool_call_id", callId).put("name", name).put("content", text)
      }
      // Le risposte "tool" dell'API OpenAI sono solo testo: la foto va in un messaggio utente.
      if (photos.isNotEmpty()) {
        val parts = JSONArray().put(JSONObject().put("type", "text").put("text", "Photo from the glasses camera:"))
        photos.forEach { jpeg ->
          parts.put(
              JSONObject()
                  .put("type", "image_url")
                  .put(
                      "image_url",
                      JSONObject().put("url", "data:image/jpeg;base64," + java.util.Base64.getEncoder().encodeToString(jpeg)),
                  )
          )
        }
        history += JSONObject().put("role", "user").put("content", parts)
      }
      status(thinking())
    }
    return null
  }

  /** Richiesta secca senza storia ne' strumenti; [model] null = quello della configurazione. */
  fun quick(system: String, text: String, maxTokens: Long, model: String? = null): String {
    val c = config()
    val messages =
        JSONArray()
            .put(JSONObject().put("role", "system").put("content", system))
            .put(JSONObject().put("role", "user").put("content", text))
    val body =
        JSONObject()
            .put("model", model ?: c.model)
            .put("messages", messages)
            .put("max_tokens", maxTokens)
            .put("stream", false)
    return cleanText(post(c, body).getJSONObject("message").content())
  }

  /** Prova veloce dalle impostazioni: restituisce la risposta del modello. */
  fun test(): String = quick("Reply with one short sentence.", "Say hi.", 40)

  /** Chiede una risposta; un server locale che non accetta strumenti o immagini si adatta e riprova. */
  private fun chat(c: Config, system: String, tools: List<AgentTool>): JSONObject {
    while (true) {
      val messages = JSONArray().put(JSONObject().put("role", "system").put("content", system))
      history.forEach { messages.put(it) }
      val body =
          JSONObject()
              .put("model", c.model)
              .put("messages", messages)
              .put("max_tokens", 4096)
              .put("stream", false)
      c.extra.forEach { (k, v) -> body.put(k, v) }
      val allTools = JSONArray()
      if (toolsOk) tools.forEach { allTools.put(it.toOpenAi()) }
      c.serverTools.forEach { allTools.put(it) }
      if (allTools.length() > 0) body.put("tools", allTools)
      try {
        return post(c, body)
      } catch (e: ChatApiException) {
        // Un 403 e' un blocco (rifiuto, moderazione, guardrail): mai riprovare togliendo qualcosa.
        if (e.status !in 400..499 || e.status == 403) throw e
        val err = e.body.lowercase()
        when {
          // Anche su OpenRouter: un modello solo testo rifiuta la foto, si continua senza.
          visionOk && hasImages() && (IMAGE_HINTS.any { it in err } || !toolsOk) -> {
            log("model can't see images, dropping them: ${e.body.take(200)}")
            visionOk = false
            stripImages()
          }
          !c.adaptive -> throw e
          toolsOk && body.has("tools") -> {
            log("server refused tools, retrying without: ${e.body.take(200)}")
            toolsOk = false
          }
          visionOk && hasImages() -> {
            visionOk = false
            stripImages()
          }
          else -> throw e
        }
      }
    }
  }

  private fun hasImages() = history.any { it.opt("content") is JSONArray }

  private fun stripImages() {
    for (i in history.indices) {
      if (history[i].opt("content") is JSONArray) {
        history[i] = JSONObject().put("role", "user").put("content", NO_VISION_NOTE)
      }
    }
  }

  /** POST /chat/completions, restituisce choices[0] (message + finish_reason). */
  private fun post(c: Config, body: JSONObject): JSONObject {
    val base = c.url.trim().trimEnd('/')
    require(base.isNotEmpty()) { "Server address not set" }
    val req =
        Request.Builder()
            .url("$base/chat/completions")
            .post(body.toString().toRequestBody(JSON))
            .apply {
              c.key?.takeIf { it.isNotBlank() }?.let { header("Authorization", "Bearer $it") }
              c.headers.forEach { (k, v) -> header(k, v) }
            }
            .build()
    var attempt = 0
    while (true) {
      try {
        http.newCall(req).execute().use { res ->
          val text = res.body?.string().orEmpty()
          if (!res.isSuccessful) throw ChatApiException(res.code, text)
          val json = JSONObject(text)
          // OpenRouter puo' rispondere 200 con un oggetto "error", al posto della scelta o dentro.
          val choice = json.optJSONArray("choices")?.optJSONObject(0)
          val error = choice?.optJSONObject("error") ?: json.optJSONObject("error")
          if (choice == null || error != null) throw ChatApiException(error?.optInt("code", 502) ?: 502, text)
          return choice
        }
      } catch (e: IOException) {
        val retryable = e !is ChatApiException || e.status == 408 || e.status == 429 || e.status >= 500
        if (!retryable || attempt >= c.retries) throw e
        attempt++
        log("retry $attempt after: ${e.message?.take(200)}")
        Thread.sleep(RETRY_DELAY_MS * attempt)
      }
    }
  }

  private suspend fun runTool(
      tool: AgentTool?,
      name: String,
      rawArgs: Any?,
      status: (String) -> Unit,
  ): ToolOutput {
    if (tool == null) return fail("Strumento sconosciuto: $name")
    val args =
        when (rawArgs) {
          is JSONObject -> rawArgs
          is String -> runCatching { JSONObject(rawArgs.ifBlank { "{}" }) }.getOrDefault(JSONObject())
          else -> JSONObject()
        }
    tool.status?.let(status)
    return try {
      tool.run(Args(args.toMap()))
    } catch (e: kotlinx.coroutines.CancellationException) {
      throw e
    } catch (e: Exception) {
      log("tool $name: $e")
      fail("Errore nello strumento: ${e.message ?: e.javaClass.simpleName}")
    }
  }

  /** android.util.Log non esiste nei test JVM. */
  private fun log(msg: String) {
    runCatching { Log.w(TAG, msg) }
  }

  companion object {
    private const val TAG = "ChatBrain"
    private const val MAX_HISTORY = 40
    private const val RETRY_DELAY_MS = 1_000L
    private val JSON = "application/json".toMediaType()
    private const val NO_VISION_NOTE =
        "The photo was taken but this model cannot see images. Tell the user briefly that vision " +
            "needs a model with image support (e.g. a 'vision' model)."
    private val IMAGE_HINTS = listOf("image", "vision", "multimodal", "image_url")
    private val POLICY_ERRORS = setOf("refusal", "content_policy_violation")

    /** Blocco di OpenRouter: rifiuto o filtro tipizzato, oppure input segnalato dalla moderazione. */
    private fun isPolicyBlock(body: String): Boolean {
      // Stesso ordine di post(): prima l'errore dentro la scelta, poi quello in cima.
      val meta =
          runCatching {
                val json = JSONObject(body)
                val error = json.optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("error") ?: json.optJSONObject("error")
                error?.optJSONObject("metadata")
              }
              .getOrNull() ?: return false
      return meta.optString("error_type") in POLICY_ERRORS || meta.has("flagged_input") || meta.has("reasons")
    }

    /** Su Android optString trasforma un null JSON nel testo "null". */
    private fun JSONObject.content(): String = if (isNull("content")) "" else optString("content", "")

    /** Tolgo il ragionamento dei modelli "thinking" (<think>...</think>) dal testo da leggere. */
    fun cleanText(s: String): String = s.replace(Regex("(?s)<think>.*?</think>"), "").trim()

    private fun JSONObject.toMap(): Map<String, Any?> =
        keys().asSequence().associateWith { k ->
          when (val v = opt(k)) {
            JSONObject.NULL -> null
            is JSONObject -> v.toMap()
            is JSONArray -> (0 until v.length()).map { v.opt(it) }
            else -> v
          }
        }

    private fun AgentTool.toOpenAi(): JSONObject {
      val props = JSONObject()
      params.forEach { p ->
        props.put(
            p.name,
            JSONObject().put("type", p.type).put("description", p.description).apply {
              p.enum?.let { put("enum", JSONArray(it)) }
            },
        )
      }
      val schema = JSONObject().put("type", "object").put("properties", props)
      val required = params.filter { it.required }.map { it.name }
      if (required.isNotEmpty()) schema.put("required", JSONArray(required))
      return JSONObject()
          .put("type", "function")
          .put("function", JSONObject().put("name", name).put("description", description).put("parameters", schema))
    }
  }
}

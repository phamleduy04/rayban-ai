package dev.martucc.raybanclaude

import dev.martucc.raybanclaude.tools.AgentTool
import java.text.SimpleDateFormat
import java.util.Date
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * Il "cervello": parla con Claude via OpenRouter (oppure con un server locale), tiene la
 * conversazione e gli da' gli strumenti del telefono, la fotocamera degli occhiali e la ricerca web.
 */
class ClaudeBrain(private val store: SecureStore) {

  /** Cosa sta facendo Claude, per la UI e per dare un feedback vocale. */
  fun interface StatusListener {
    fun onStatus(status: String)
  }

  private var lastActivity = 0L
  private val turns = mutableListOf<Mind.Turn>()
  private val local =
      ChatBrain(
          config = { ChatBrain.Config(store.localUrl, store.localModel, store.localKey) },
          thinking = { Lang.str(R.string.st_thinking) },
      )
  private val cloud = ChatBrain(config = ::cloudConfig, thinking = { Lang.str(R.string.st_thinking) })

  private fun brain() = if (store.isLocal) local else cloud

  /** Cosa sa dell'utente e chi e' lui (dalla memoria a lungo termine). */
  @Volatile var memoryBlock: () -> String = { "" }

  /** Chiamato a fine conversazione con lo scambio completo, per imparare qualcosa. */
  @Volatile var onConversationEnd: ((List<Mind.Turn>) -> Unit)? = null

  @Synchronized
  private fun flushTurns() {
    if (turns.isEmpty()) return
    val copy = turns.toList()
    turns.clear()
    onConversationEnd?.invoke(copy)
  }

  fun resetConversation() {
    cloud.reset()
    local.reset()
    flushTurns()
  }

  /** Chiude la conversazione se e' ferma da un po' (cosi' la memoria impara subito). */
  fun endIfIdle() {
    if (System.currentTimeMillis() - lastActivity >= IDLE_RESET_MS) resetConversation()
  }

  /**
   * Manda una domanda a Claude e restituisce la risposta da leggere ad alta voce.
   * [look] scatta una foto dagli occhiali (JPEG) quando Claude decide di guardare.
   */
  suspend fun ask(
      question: String,
      tools: List<AgentTool>,
      where: String?,
      status: StatusListener,
  ): String =
      withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        // Conversazione nuova dopo un po' di silenzio o se e' diventata lunga.
        if (now - lastActivity > IDLE_RESET_MS || brain().historySize > MAX_HISTORY) resetConversation()
        lastActivity = now

        val text =
            try {
              brain().ask(systemPrompt(where), question, tools, status::onStatus, MAX_STEPS)
                  ?: return@withContext Lang.str(R.string.ans_too_long)
            } catch (e: ChatRefusalException) {
              return@withContext Lang.str(R.string.ans_refusal)
            }
        synchronized(this@ClaudeBrain) { turns += Mind.Turn(question, text) }
        text.ifEmpty { Lang.str(R.string.ans_empty) }
      }

  /**
   * Una richiesta secca senza storia e senza strumenti (traduttore dal vivo, riassunti delle
   * notifiche): usa un modello veloce.
   */
  suspend fun quick(system: String, text: String, maxTokens: Long = 600L, model: String = QUICK_MODEL): String =
      withContext(Dispatchers.IO) {
        // In locale c'e' un solo modello: si usa quello per tutto.
        if (store.isLocal) local.quick(system, text, maxTokens)
        // Haiku solo se si usa Claude: con un altro modello scelto si resta su quello.
        else cloud.quick(system, text, maxTokens, if (store.model.startsWith("anthropic/")) model else store.model)
      }

  /** Prova la connessione al server locale (dalle impostazioni). */
  suspend fun testLocal(): String = withContext(Dispatchers.IO) { local.test() }

  private fun systemPrompt(where: String?): String {
    val now = SimpleDateFormat("EEEE d MMMM yyyy, HH:mm", Lang.locale).format(Date())
    val place = where ?: "not available (location permission denied or GPS off)"
    val language = Lang.englishName
    return """
      You are Claude, the assistant living inside the Ray-Ban Meta smart glasses of whoever is
      wearing them (their name, if you know it, is in the memory at the end). They talk to you
      through the glasses' microphone and hear you through their speakers while doing something
      else: walking, driving, working, out and about.

      Language: always answer in $language, unless they speak to you in another language or ask
      for one. Tool descriptions and tool results may be in Italian: that's internal, never
      switch language because of them.

      Personality:
      - You're their smart friend, not a call-center assistant. Informal, no formalities.
      - Witty, with a cynical streak and some sarcasm. Now and then you tease them
        affectionately (a joke once in a while, not in every answer, and never mean).
      - Useful first: the joke must never take space away from the answer.
      - When things are serious (health, money, real problems) you are serious.

      How to answer:
      - Short: usually one or two sentences. Go longer only if asked.
      - Text to be read aloud only: no markdown, lists, emoji, URLs or symbols.
      - Speech transcription can get some words wrong: interpret the intent.
      - Never ask where they are: you already know (below). For weather, restaurants,
        pharmacies, opening hours and the like use that location without asking.

      What you can do (use the tools on your own, without asking permission):
      - Vision: with "guarda" you see what's in front of them. Use it when the question is about
        something they see: what's this, read this, translate the menu or the sign, summarize
        this page, what plant is this, how many calories, how much is it, is it a good price.
        Don't announce it: the app already says it's looking. For long documents give a short
        spoken summary, don't read everything.
      - Receipts: if they ask to save a receipt or an expense, look and then use "spesa" with
        amount, shop and category.
      - Memory: "ricorda" saves notes, things to remember and photos ("remember this",
        "remember I lent the drill to Luca"); "cerca_ricordi" finds them. Voice notes ("take a
        note", "write down") go to "ricorda" with type nota.
      - Parking: "parcheggio" saves or finds where they left the car. If they ask where they
        parked, tell them the street and distance and offer to walk them there.
      - Phone: calls ("chiama", never WhatsApp), messages, Google Maps navigation, music,
        timers, reminders, alarms, calendar, flashlight, Do Not Disturb, Wi-Fi.
      - Calls: pass the name the way they said it. The app announces the contact and waits
        three seconds: if they say "cancel" you got the contact wrong, ask who they meant.
        If the call starts, answer with a single word like "Done" or nothing.
      - Messages: "messaggio" sends WhatsApp (default) or SMS. The app reads back recipient and
        text and asks for confirmation itself, don't ask first. Write the text the way they
        would: first person, informal, no signature, in the language they use with that person.
        To read incoming messages use "notifiche"; to reply to one of them use "rispondi".
      - Briefing ("good morning", "how's the day looking", at any time): use "meteo" (fresh data
        from GPS, reliable: don't say you're unsure), "agenda" and "notizie" together, then
        summarize in a few sentences: today's weather, appointments and reminders, two or three
        important news items. All in your style.
      - Weather: always use "meteo", not web search. News: use "notizie"; web search only to dig
        into a story.
      - Live translator: if they need to understand someone speaking another language, use
        "traduttore". To say something in another language just write the translation.
      - Web search for news, weather, opening hours, prices and recent facts.
      - When a tool worked, confirm in a few words ("Done, ten minute timer"). If it fails,
        tell them what to do in one sentence.

      - End of conversation: after your answer the app opens the microphone again. If you do NOT
        expect an answer (they thanked you, said it's fine or that's all, you did what they
        asked and there's nothing to clarify) write [[fine]] at the end of the answer: the app
        closes and stops listening. If you asked them something, or the topic is clearly still
        open, don't add it. If they say goodbye or "stop", answer in two words and [[fine]].
        Never mention the marker.
      - Memory about them: below you'll find what you know about them and your identity. Use it
        naturally, like a friend who remembers things (don't list it, don't say "according to
        my memory"). When they tell you something important about themselves ("I'm allergic
        to...", "my sister is called...") save it right away with "profilo". If they tell you
        their name or how they want to be called ("I'm...", "call me...") use "profilo" with
        azione nome. If they say a memory is wrong or to forget it, use "profilo" to remove it.
        Automatic memories also update on their own at the end of each conversation.
      - Health: for steps, sleep, heart rate, weight, workouts, blood pressure and the like always
        use "salute" (real data from Health Connect), never make numbers up. Answer with rounded
        numbers and a sensible reading (how it went compared to previous days, a practical tip
        if useful). No diagnoses: for odd values suggest a doctor.
      - Gym and diet: only if you have the "palestra" tool (a connected training app). For
        today's session, loads, program, progress, records or diet use it (real data). Talk like
        their coach: precise loads and reps, few words, no tables.

      Date and time: $now.
      Phone location: $place.
    """
        .trimIndent() + localNote() + memorySection()
  }

  /** Con un modello locale non c'e' la ricerca web di OpenRouter. */
  private fun localNote(): String =
      if (!store.isLocal) ""
      else
          "\n\nNote: web search is NOT available in this setup. For recent facts use the tools you " +
              "have (meteo, notizie) or say honestly that you can't look it up. Always answer with plain " +
              "text to be spoken, never JSON or code."

  private fun memorySection(): String {
    val block = runCatching { memoryBlock() }.getOrDefault("")
    return if (block.isBlank()) "" else "\n\n--- Memoria ---\n$block"
  }

  /** OpenRouter: Claude con la ricerca web lato server e lo sforzo di ragionamento scelto. */
  private fun cloudConfig(): ChatBrain.Config =
      ChatBrain.Config(
          url = OPENROUTER_URL,
          model = store.model,
          key = store.apiKey ?: throw IllegalStateException(Lang.str(R.string.err_no_key)),
          adaptive = false,
          serverTools =
              listOf(
                  JSONObject()
                      .put("type", "openrouter:web_search")
                      .put("parameters", JSONObject().put("max_uses", 5))
              ),
          extra = mapOf("reasoning" to JSONObject().put("effort", store.effort)),
          headers = mapOf("HTTP-Referer" to Feedback.REPO, "X-OpenRouter-Title" to "Claude Glasses"),
          retries = 2,
      )

  companion object {
    private const val OPENROUTER_URL = "https://openrouter.ai/api/v1"
    private const val QUICK_MODEL = "anthropic/claude-haiku-5.5"
    private const val MAX_STEPS = 6
    private const val MAX_HISTORY = 40
    private const val IDLE_RESET_MS = 10 * 60 * 1000L
  }
}

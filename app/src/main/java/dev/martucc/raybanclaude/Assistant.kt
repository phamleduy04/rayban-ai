package dev.martucc.raybanclaude

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import androidx.core.content.ContextCompat
import android.app.NotificationManager
import android.media.AudioManager
import dev.martucc.raybanclaude.tools.Toolbox
import dev.martucc.raybanclaude.tools.VoiceUi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Il cuore dell'app, unico per tutto il processo: lo usano sia la schermata sia il servizio in
 * background che ascolta "Hey Claude". Cosi' la conversazione continua anche a schermo spento.
 */
object Assistant {

  enum class Phase {
    IDLE,
    WAITING_WAKE,
    LISTENING,
    THINKING,
    SPEAKING,
  }

  data class Exchange(val question: String, val answer: String, val photo: Bitmap? = null)

  data class UiState(
      val phase: Phase = Phase.IDLE,
      val status: String = Lang.str(R.string.st_ready),
      val partial: String = "",
      val history: List<Exchange> = emptyList(),
      val hasApiKey: Boolean = false,
      /** Pronto a rispondere (chiave OpenRouter, oppure server locale configurato). */
      val ready: Boolean = false,
      val provider: String = SecureStore.PROVIDER_OPENROUTER,
      val localUrl: String = "",
      val localModel: String = "",
      val hasLocalKey: Boolean = false,
      val hasElevenKey: Boolean = false,
      val conversationMode: Boolean = true,
      val wakeEnabled: Boolean = false,
      val model: String = SecureStore.DEFAULT_MODEL,
      val effort: String = "low",
      val elevenVoiceId: String = SecureStore.DEFAULT_ELEVEN_VOICE,
      val androidVoice: String? = null,
      val readMessages: Boolean = true,
      val musicWake: String = SecureStore.MUSIC_WAKE_PHONE,
      val chimeStyle: String = Chime.DEFAULT,
      val wakeSensitivity: String = "normale",
      val idleListen: String = "tocco",
      val metaSpeech: Boolean = false,
      val hasCartesiaKey: Boolean = false,
      val cartesiaVoiceName: String? = null,
      /** 0 = non disponibile, 1 = da aggiornare/installare, 2 = disponibile ma non collegato, 3 = collegato. */
      val health: Int = 0,
      val modelDownload: Int? = null,
      val voiceEngine: String = SecureStore.ENGINE_PIPER,
      val piperVoice: String = NeuralVoice.DEFAULT,
      val piperReady: Boolean = false,
      val voiceDownload: Int? = null,
      val error: String? = null,
  )

  private const val TAG = "Assistant"
  private const val IDLE_DIGEST_MS = 10 * 60 * 1000L + 5_000L

  // ---------------------------------------------------------------- Memoria (per la UI)

  val importPrompt: String
    get() = Mind.IMPORT_PROMPT

  /** Importa la risposta di un'altra AI; [done] riceve un messaggio da mostrare. */
  fun importMemory(text: String, done: (String) -> Unit) {
    scope.launch {
      val msg =
          try {
            val n = withContext(Dispatchers.IO) { mind.importFrom(text) }
            if (n == 0) Lang.str(R.string.import_nothing)
            else Lang.str(R.string.import_done, n)
          } catch (e: CancellationException) {
            throw e
          } catch (e: Exception) {
            Log.e(TAG, "import", e)
            Lang.str(R.string.import_failed, e.message ?: "")
          }
      done(msg)
    }
  }

  /** Salva tutta la memoria in Documenti/Claude/memoria.json. */
  fun exportMemory() {
    scope.launch(Dispatchers.IO) {
      memory.writeDocument("", "memoria.json", "application/json", profile.toJson().toString(2), replace = true)
    }
  }

  /** Fa ripensare a Claude la sua identita' adesso. */
  fun reflectNow(done: () -> Unit) {
    scope.launch {
      runCatching { withContext(Dispatchers.IO) { mind.reflect() } }
      done()
    }
  }
  /** Short goodbyes when the user ends the conversation (see Phrases for the stop words). */
  private val GOODBYES
    get() = Lang.str(R.string.goodbyes).split('|')
  /** Claude mette questo segno in fondo quando non si aspetta risposta: niente riascolto. */
  private const val END_MARK = "[[fine]]"

  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
  private lateinit var appContext: Context
  lateinit var store: SecureStore
    private set
  lateinit var glasses: GlassesManager
    private set
  lateinit var speaker: Speaker
    private set
  private lateinit var router: AudioRouter
  private lateinit var listener: Listener
  private lateinit var brain: ClaudeBrain
  private lateinit var wake: WakeWordDetector
  private lateinit var phone: PhoneActions
  private lateinit var location: LocationHelper
  private lateinit var memory: MemoryStore
  private lateinit var reminders: Reminders
  private lateinit var toolbox: Toolbox
  lateinit var profile: Profile
    private set
  private lateinit var mind: Mind
  private var digestJob: Job? = null
  private lateinit var device: DeviceControls
  /** Dopo una telefonata la conversazione si chiude e si aspetta la fine della chiamata. */
  private var callStarted = false
  /** Foto scattata durante la domanda corrente (per la cronologia nell'app). */
  private var currentPhoto: Bitmap? = null
  /** Traduttore da avviare dopo la risposta corrente: (codice lingua, nome). */
  private var pendingTranslator: Pair<String, String>? = null
  /** Contesto da aggiungere alla prossima domanda (es. il messaggio appena letto). */
  private var pendingContext: String? = null
  /** La schermata dell'app e' visibile (si possono aprire altre app senza permessi extra). */
  @Volatile var isInForeground = false

  private sealed interface WakeEvent {
    data object Wake : WakeEvent
    data object Music : WakeEvent
    /** L'ascolto tramite Meta non e' disponibile (sdk, occhiali o permessi): si torna al Bluetooth. */
    data object MetaUnavailable : WakeEvent
    data class Announce(val text: String, val context: String?) : WakeEvent
  }

  private val announcements = Channel<WakeEvent.Announce>(Channel.BUFFERED)

  private val _ui = MutableStateFlow(UiState())
  val ui: StateFlow<UiState> = _ui.asStateFlow()

  private var sessionJob: Job? = null
  private var wakeJob: Job? = null
  /** Dopo un errore dell'ascolto tramite Meta, si riprova solo dopo questo istante. */
  @Volatile private var metaPausedUntil = 0L
  private val manualTrigger = Channel<Unit>(Channel.CONFLATED)
  private var initialized = false

  fun init(context: Context) {
    if (initialized) return
    initialized = true
    appContext = context.applicationContext
    store = SecureStore(appContext)
    glasses = GlassesManager(appContext, scope)
    router = AudioRouter(appContext)
    listener = Listener(appContext)
    speaker = Speaker(appContext, store)
    brain = ClaudeBrain(store)
    wake = WakeWordDetector(appContext)
    wake.minConfidence = WakeWordDetector.confidenceFor(store.wakeSensitivity)
    phone = PhoneActions(appContext)
    location = LocationHelper(appContext)
    memory = MemoryStore.get(appContext)
    reminders = Reminders(appContext)
    device = DeviceControls(appContext)
    profile = Profile.get(appContext)
    mind = Mind(brain, profile, store)
    brain.memoryBlock = { profile.promptBlock() }
    brain.onConversationEnd = { turns -> scope.launch(Dispatchers.IO) { runCatching { mind.digest(turns) } } }
    toolbox = Toolbox(appContext, voiceUi, phone, location, memory, reminders, profile)
    Reminders.ensureChannel(appContext)
    Chime.init(appContext)
    Chime.style = store.chimeStyle
    refreshHealth()
    if (speaker.neural.crashedLastTime()) {
      // L'ultima volta la voce neurale ha fatto chiudere l'app: torno alla voce di Android.
      store.voiceEngine = SecureStore.ENGINE_ANDROID
      _ui.update {
        it.copy(error = Lang.str(R.string.err_neural_crash))
      }
    }
    refreshSettings()
    prepareVoice(onlyUnmetered = true)
  }

  private fun refreshSettings() =
      _ui.update {
        it.copy(
            hasApiKey = store.apiKey != null,
            ready = store.isConfigured,
            provider = store.provider,
            localUrl = store.localUrl,
            localModel = store.localModel,
            hasLocalKey = store.localKey != null,
            hasElevenKey = store.elevenKey != null,
            conversationMode = store.conversationMode,
            wakeEnabled = store.wakeWordEnabled,
            model = store.model,
            effort = store.effort,
            elevenVoiceId = store.elevenVoiceId,
            androidVoice = store.androidVoice,
            readMessages = store.readMessages,
            musicWake = store.musicWake,
            chimeStyle = store.chimeStyle,
            wakeSensitivity = store.wakeSensitivity,
            idleListen = store.idleListen,
            metaSpeech = store.metaSpeech,
            hasCartesiaKey = store.cartesiaKey != null,
            cartesiaVoiceName = store.cartesiaVoiceName,
            voiceEngine = store.voiceEngine,
            piperVoice = NeuralVoice.forLanguage(store.piperVoice),
            piperReady = speaker.neural.isDownloaded(NeuralVoice.forLanguage(store.piperVoice)),
        )
      }

  fun saveSettings(
      apiKey: String?,
      elevenKey: String?,
      clearEleven: Boolean,
      elevenVoiceId: String,
      androidVoice: String?,
      model: String,
      effort: String,
      conversationMode: Boolean,
  ) {
    if (apiKey != null) store.apiKey = apiKey
    if (clearEleven) store.elevenKey = null else if (elevenKey != null) store.elevenKey = elevenKey
    store.elevenVoiceId = elevenVoiceId
    store.androidVoice = androidVoice
    store.model = model
    store.effort = effort
    store.conversationMode = conversationMode
    speaker.applyAndroidVoice()
    refreshSettings()
  }

  /** Scarica (se serve) e scalda la voce neurale scelta. */
  fun prepareVoice(onlyUnmetered: Boolean = false) {
    if (store.voiceEngine != SecureStore.ENGINE_PIPER) return
    val id = NeuralVoice.forLanguage(store.piperVoice)
    if (_ui.value.voiceDownload != null) return
    scope.launch {
      try {
        if (!speaker.neural.isDownloaded(id)) {
          if (onlyUnmetered && isMetered()) return@launch
          _ui.update { it.copy(voiceDownload = 0) }
          speaker.neural.download(id) { p -> _ui.update { it.copy(voiceDownload = p) } }
        }
        speaker.neural.warmUp(id)
      } catch (e: CancellationException) {
        throw e
      } catch (e: Throwable) {
        Log.e(TAG, "voce neurale", e)
        _ui.update { it.copy(error = Lang.str(R.string.err_voice_download, e.message ?: "")) }
      } finally {
        _ui.update { it.copy(voiceDownload = null) }
        refreshSettings()
      }
    }
  }

  private fun isMetered(): Boolean {
    val cm = appContext.getSystemService(android.net.ConnectivityManager::class.java)
    return cm.isActiveNetworkMetered
  }

  fun setVoice(engine: String, piperVoice: String) {
    store.voiceEngine = engine
    store.piperVoice = piperVoice
    refreshSettings()
    prepareVoice()
  }

  /** Sceglie il cervello: Claude (OpenRouter) o un server compatibile OpenAI (Ollama...). */
  fun setProvider(provider: String) {
    store.provider = provider
    brain.resetConversation()
    refreshSettings()
  }

  /** Salva il server locale; [key] null = lascia com'e', "" = cancella. */
  fun saveLocal(url: String, model: String, key: String?) {
    store.localUrl = url
    store.localModel = model
    if (key != null) store.localKey = key
    brain.resetConversation()
    refreshSettings()
  }

  /** Prova il server locale e passa il risultato a [done] (testo da mostrare). */
  fun testLocal(done: (ok: Boolean, message: String) -> Unit) {
    scope.launch {
      val result =
          try {
            val reply = brain.testLocal()
            true to Lang.str(R.string.set_local_test_ok, reply.take(120))
          } catch (e: CancellationException) {
            throw e
          } catch (e: Exception) {
            Log.w(TAG, "local test", e)
            false to localError(e)
          }
      done(result.first, result.second)
    }
  }

  /** Catalogo dei modelli OpenRouter per le impostazioni; null se non si riesce a scaricarlo. */
  suspend fun loadModels(): List<OpenRouterModels.Model>? =
      try {
        OpenRouterModels.list()
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        Log.w(TAG, "models", e)
        null
      }

  private fun localError(e: Exception): String =
      when (e) {
        is ChatApiException ->
            if (e.status == 401 || e.status == 403) Lang.str(R.string.err_api_key)
            else if (e.status == 404) Lang.str(R.string.err_local_404, store.localModel)
            else Lang.str(R.string.err_local_status, e.status)
        is java.io.IOException -> Lang.str(R.string.err_local_unreachable, store.localUrl)
        else -> Lang.str(R.string.err_wrong, e.message ?: "")
      }

  fun setIdleListen(mode: String) {
    store.idleListen = mode
    refreshSettings()
  }

  /**
   * Tocco sul touchpad degli occhiali (tasto play/pausa Bluetooth) arrivato a noi: se non suona
   * musica ci chiama. Con la musica in corso i tocchi restano al lettore musicale.
   */
  fun onHeadsetTap(): Boolean {
    if (!initialized || device.musicActive) return false
    toggleTalk()
    return true
  }

  fun setWakeSensitivity(level: String) {
    store.wakeSensitivity = level
    wake.minConfidence = WakeWordDetector.confidenceFor(level)
    refreshSettings()
  }

  fun setChimeStyle(id: String) {
    store.chimeStyle = id
    Chime.style = id
    refreshSettings()
    Chime.preview(id)
  }

  // ---------------------------------------------------------------- Cartesia

  fun setCartesiaKey(key: String?) {
    store.cartesiaKey = key?.trim()?.ifEmpty { null }
    if (store.cartesiaKey == null && store.voiceEngine == SecureStore.ENGINE_CARTESIA) {
      store.voiceEngine = SecureStore.ENGINE_PIPER
    }
    refreshSettings()
  }

  /** Scarica l'elenco delle voci italiane; [done] riceve la lista o un messaggio d'errore. */
  fun loadCartesiaVoices(done: (List<Triple<String, String, String>>?, String?) -> Unit) {
    val key = store.cartesiaKey ?: return done(null, Lang.str(R.string.err_cartesia_key))
    scope.launch {
      try {
        val list = speaker.cartesiaVoices(key)
        done(list, if (list.isEmpty()) Lang.str(R.string.err_cartesia_none) else null)
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        done(null, if (e.message?.contains("401") == true) Lang.str(R.string.err_key_invalid) else Lang.str(R.string.err_generic, e.message ?: ""))
      }
    }
  }

  fun setCartesiaVoice(id: String, name: String) {
    store.cartesiaVoiceId = id
    store.cartesiaVoiceName = name
    store.voiceEngine = SecureStore.ENGINE_CARTESIA
    refreshSettings()
    previewVoice()
  }

  // ---------------------------------------------------------------- Health Connect

  /** Impostato da MainActivity: apre la schermata dei permessi di Health Connect. */
  var requestHealth: ((Set<String>) -> Unit)? = null

  fun refreshHealth() {
    if (!initialized) return
    scope.launch {
      val h = Health(appContext)
      val v =
          when (h.status()) {
            androidx.health.connect.client.HealthConnectClient.SDK_AVAILABLE -> if (h.connected()) 3 else 2
            androidx.health.connect.client.HealthConnectClient.SDK_UNAVAILABLE_PROVIDER_UPDATE_REQUIRED -> 1
            else -> 0
          }
      _ui.update { it.copy(health = v) }
    }
  }

  fun connectHealth() {
    if (_ui.value.health == 1) {
      // Health Connect va installato/aggiornato dal Play Store.
      val uri =
          android.net.Uri.parse("market://details?id=com.google.android.apps.healthdata&url=healthconnect%3A%2F%2Fonboarding")
      runCatching {
        appContext.startActivity(
            android.content.Intent(android.content.Intent.ACTION_VIEW, uri)
                .setPackage("com.android.vending")
                .putExtra("overlay", true)
                .putExtra("callerId", appContext.packageName)
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        )
      }
      return
    }
    requestHealth?.invoke(Health.ALL_PERMISSIONS)
  }

  /** Apre le impostazioni di Health Connect (per togliere o cambiare i permessi). */
  fun openHealthSettings() {
    val intent =
        if (android.os.Build.VERSION.SDK_INT >= 34) {
          android.content.Intent(android.health.connect.HealthConnectManager.ACTION_MANAGE_HEALTH_PERMISSIONS)
              .putExtra(android.content.Intent.EXTRA_PACKAGE_NAME, appContext.packageName)
        } else {
          android.content.Intent(androidx.health.connect.client.HealthConnectClient.ACTION_HEALTH_CONNECT_SETTINGS)
        }
    runCatching { appContext.startActivity(intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) }
  }

  fun setMetaSpeech(on: Boolean) {
    store.metaSpeech = on
    metaPausedUntil = 0L
    refreshSettings()
    if (wakeJob?.isActive == true && sessionJob?.isActive != true) {
      // Riparte il ciclo per cambiare subito modo di ascolto.
      wakeJob?.cancel()
      wakeJob = scope.launch { wakeLoop() }
    }
  }

  fun setMusicWake(mode: String) {
    store.musicWake = mode
    refreshSettings()
  }

  fun setReadMessages(on: Boolean) {
    store.readMessages = on
    refreshSettings()
  }

  fun newConversation() {
    brain.resetConversation()
    _ui.update { it.copy(history = emptyList()) }
  }

  fun dismissError() = _ui.update { it.copy(error = null) }

  fun previewVoice() {
    scope.launch {
      say(profile.userName?.let { Lang.str(R.string.voice_preview_name, it) } ?: Lang.str(R.string.voice_preview))
      if (wakeJob?.isActive != true && sessionJob?.isActive != true) router.release()
    }
  }

  // ---------- Bottone e domande scritte ----------

  fun toggleTalk() {
    when {
      sessionJob?.isActive == true -> stopSession()
      wakeJob?.isActive == true -> manualTrigger.trySend(Unit)
      else -> sessionJob = scope.launch { conversation() }
    }
  }

  fun askTyped(text: String) {
    if (text.isBlank() || sessionJob?.isActive == true) return
    sessionJob = scope.launch {
      try {
        handleQuestion(text.trim())
      } finally {
        if (wakeJob?.isActive != true) setPhase(Phase.IDLE, Lang.str(R.string.st_ready))
      }
    }
  }

  fun stopSession() {
    sessionJob?.cancel()
    sessionJob = null
    speaker.stop()
  }

  // ---------- "Hey Claude" ----------

  /** Accende/spegne l'ascolto continuo (tramite il servizio in primo piano). */
  fun setWakeEnabled(on: Boolean) {
    store.wakeWordEnabled = on
    refreshSettings()
    val intent = Intent(appContext, AssistantService::class.java)
    runCatching {
          if (on) ContextCompat.startForegroundService(appContext, intent)
          else appContext.stopService(intent)
        }
        .onFailure { e ->
          Log.e(TAG, "service", e)
          store.wakeWordEnabled = false
          refreshSettings()
          _ui.update { it.copy(error = Lang.str(R.string.err_wake_start, e.message ?: "")) }
        }
  }

  /** Chiamato dal servizio. */
  fun startWakeLoop() {
    if (wakeJob?.isActive == true) return
    wakeJob = scope.launch { wakeLoop() }
  }

  fun stopWakeLoop() {
    wakeJob?.cancel()
    wakeJob = null
    stopSession()
    router.release()
    setPhase(Phase.IDLE, Lang.str(R.string.st_ready))
  }

  private suspend fun wakeLoop() {
    try {
      if (!wake.isModelReady) {
        setPhase(Phase.IDLE, Lang.str(R.string.st_wake_download))
        wake.ensureModel { p -> _ui.update { it.copy(modelDownload = p) } }
        _ui.update { it.copy(modelDownload = null) }
      }
      while (true) {
        val music = device.musicActive
        // L'ascolto tramite Meta tiene "occupati" gli occhiali (touchpad, tasto foto/video, Hey Meta):
        // con musica o video in corso non si usa mai.
        val useMeta = store.metaSpeech && !music && System.currentTimeMillis() > metaPausedUntil
        val event =
            when {
              useMeta -> {
                // Ascolto con il riconoscimento vocale degli occhiali (SDK Meta): niente canale
                // "chiamata", l'audio degli occhiali resta sempre in alta qualita'.
                router.release()
                setPhase(Phase.WAITING_WAKE, Lang.str(R.string.st_wake_meta))
                waitFor(null, phoneMic = false, viaMeta = true) { device.musicActive }
              }
              !music && store.idleListen == "sempre" -> {
                router.routeToGlasses()
                setPhase(Phase.WAITING_WAKE, Lang.str(R.string.st_wake_say))
                waitFor(WakeWordDetector.scoInput(appContext), phoneMic = false) { device.musicActive || store.idleListen != "sempre" }
              }
              !music -> {
                // Niente canale "chiamata" mentre aspetto: gli occhiali restano liberi per foto,
                // video e "Hey Meta". Mi chiami toccando gli occhiali o con "Hey Claude" vicino al telefono.
                router.release()
                setPhase(Phase.WAITING_WAKE, Lang.str(R.string.st_wake_tap))
                waitFor(WakeWordDetector.builtinMic(appContext), phoneMic = true) { device.musicActive || store.idleListen != "tocco" }
              }
              store.musicWake == SecureStore.MUSIC_WAKE_PHONE -> {
                // Il canale "chiamata" verso gli occhiali rovinerebbe la musica: ascolto dal telefono.
                router.release()
                setPhase(Phase.WAITING_WAKE, Lang.str(R.string.st_wake_music_phone))
                waitFor(WakeWordDetector.builtinMic(appContext), phoneMic = true) { !device.musicActive }
              }
              store.musicWake == SecureStore.MUSIC_WAKE_GLASSES -> {
                router.routeToGlasses()
                setPhase(Phase.WAITING_WAKE, Lang.str(R.string.st_wake_music_glasses))
                waitFor(WakeWordDetector.scoInput(appContext), phoneMic = false) { false }
              }
              else -> {
                router.release()
                setPhase(Phase.WAITING_WAKE, Lang.str(R.string.st_wake_music_off))
                waitFor(null, phoneMic = false, listen = false) { !device.musicActive }
              }
            }
        when (event) {
          null,
          WakeEvent.Music -> continue
          WakeEvent.MetaUnavailable -> {
            metaPausedUntil = System.currentTimeMillis() + 2 * 60_000L
            _ui.update {
              it.copy(error = Lang.str(R.string.err_meta_speech))
            }
            continue
          }
          WakeEvent.Wake -> withMusicPaused { runSession { conversation() } }
          is WakeEvent.Announce -> withMusicPaused { runSession { announceAndListen(event) } }
        }
        // Dopo una risposta lascia respirare il Bluetooth prima di riaprire il microfono.
        delay(300)
      }
    } catch (e: CancellationException) {
      throw e
    } catch (e: Throwable) {
      Log.e(TAG, "wake loop", e)
      _ui.update { it.copy(error = "Hey Claude: ${e.message}", modelDownload = null) }
      setWakeEnabled(false)
    } finally {
      router.release()
    }
  }

  private suspend fun runSession(block: suspend () -> Unit) {
    val job = scope.launch { block() }
    sessionJob = job
    job.join()
  }

  /**
   * Attende "Hey Claude" (se [listen]), il bottone o un annuncio. Esce con [WakeEvent.Music]
   * quando [exitWhen] diventa vero (la musica parte o si ferma: cambia il microfono da usare).
   */
  private suspend fun waitFor(
      input: android.media.AudioDeviceInfo?,
      phoneMic: Boolean,
      listen: Boolean = true,
      viaMeta: Boolean = false,
      exitWhen: () -> Boolean,
  ): WakeEvent? = coroutineScope {
    val heard = async {
      if (!listen) kotlinx.coroutines.awaitCancellation()
      if (viaMeta) {
        when (glasses.awaitWakeViaSpeech(::isWakePhrase)) {
          true -> WakeEvent.Wake
          false -> null
          null -> WakeEvent.MetaUnavailable
        }
      } else if (wake.awaitWakeWord(input, phoneMic)) WakeEvent.Wake else null
    }
    val pressed = async {
      manualTrigger.receive()
      WakeEvent.Wake
    }
    val announce = async { announcements.receive() }
    val change = async {
      // Controllo rapido: appena parte un video o la musica il canale "chiamata" va chiuso
      // subito (altrimenti l'audio degli occhiali si sente compresso). Per tornare indietro
      // invece serve qualche secondo di silenzio: tra un brano e l'altro c'e' una pausa.
      val needed = if (!phoneMic && listen && (input != null || viaMeta)) 1 else 12
      var hits = 0
      while (hits < needed) {
        delay(250)
        hits = if (exitWhen()) hits + 1 else 0
      }
      WakeEvent.Music
    }
    val result: WakeEvent? = select {
      heard.onAwait { it }
      pressed.onAwait { it }
      announce.onAwait { it }
      change.onAwait { it }
    }
    coroutineContext.cancelChildren()
    result
  }

  /** Mette in pausa la musica mentre parliamo (focus audio temporaneo) e poi la fa ripartire. */
  private suspend fun withMusicPaused(block: suspend () -> Unit) {
    val am = appContext.getSystemService(AudioManager::class.java)
    val req =
        if (device.musicActive) {
          android.media.AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
              .setAudioAttributes(
                  android.media.AudioAttributes.Builder()
                      .setUsage(android.media.AudioAttributes.USAGE_ASSISTANT)
                      .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SPEECH)
                      .build()
              )
              .build()
              .also { runCatching { am.requestAudioFocus(it) } }
        } else null
    try {
      if (req != null) delay(400)
      block()
    } finally {
      req?.let { runCatching { am.abandonAudioFocusRequest(it) } }
    }
  }

  // ---------- Annunci (promemoria, messaggi in arrivo) ----------

  /**
   * Dice qualcosa negli occhiali senza che l'utente l'abbia chiesto. Se "Hey Claude" e' attivo
   * passa dal ciclo di ascolto (cosi' non si accavalla con il microfono), altrimenti parla subito.
   */
  fun announce(text: String, followUpContext: String? = null) {
    if (!initialized) return
    // Solo negli occhiali: non leggo messaggi privati dalla cassa del telefono.
    if (!router.glassesAvailable()) return
    if (wakeJob?.isActive == true) {
      announcements.trySend(WakeEvent.Announce(text, followUpContext))
    } else if (sessionJob?.isActive != true) {
      scope.launch {
        runCatching { say(text) }
        router.release()
      }
    }
  }

  private suspend fun announceAndListen(event: WakeEvent.Announce) {
    if (isInCall()) return
    say(event.text)
    if (event.context != null) {
      pendingContext = event.context
      conversation(maxSilentRounds = 1)
      pendingContext = null
    }
  }

  /** Chiamato da NotificationWatcher quando arriva un messaggio. */
  fun onIncomingMessage(m: NotificationWatcher.Incoming) {
    if (!initialized || !store.readMessages || wakeJob?.isActive != true) return
    if (isInCall()) return
    val nm = appContext.getSystemService(NotificationManager::class.java)
    if (nm.currentInterruptionFilter > NotificationManager.INTERRUPTION_FILTER_ALL) return
    val text = m.text.take(300)
    announce(
        Lang.str(R.string.say_incoming_msg, m.sender, m.app, text),
        "Ho appena letto ad alta voce all'utente questo messaggio arrivato su ${m.app} da ${m.sender}: \"$text\". " +
            if (m.reply != null) "Se vuole rispondere usa lo strumento rispondi con mittente \"${m.sender}\"."
            else "Da qui non si puo' rispondere a questo messaggio.",
    )
  }

  private fun isInCall(): Boolean {
    val am = appContext.getSystemService(AudioManager::class.java)
    return am.mode == AudioManager.MODE_IN_CALL || am.mode == AudioManager.MODE_RINGTONE
  }

  // ---------- Conversazione ----------

  private suspend fun conversation(maxSilentRounds: Int = 2) {
    if (!store.isConfigured) {
      _ui.update { it.copy(error = Lang.str(if (store.isLocal) R.string.err_no_local else R.string.err_no_key)) }
      return
    }
    try {
      var silentRounds = 0
      var answered = 0
      while (true) {
        val onGlasses = router.routeToGlasses()
        if (!onGlasses && silentRounds == 0 && _ui.value.history.isEmpty()) {
          _ui.update {
            it.copy(error = Lang.str(R.string.err_no_bt))
          }
        }
        speaker.beep(router.routed)
        setPhase(Phase.LISTENING, Lang.str(R.string.st_listening))
        val heard = listener.listenOnce { p -> _ui.update { it.copy(partial = p) } }
        _ui.update { it.copy(partial = "") }
        if (heard == null) {
          // Dopo una risposta, il silenzio vuol dire "ho finito": non insisto.
          if (store.conversationMode && answered == 0 && ++silentRounds < maxSilentRounds) continue
          break
        }
        silentRounds = 0
        if (isStopWord(heard)) {
          Chime.done(router.routed)
          say(GOODBYES.random())
          break
        }
        // "Ho capito": suono di chiusura dell'ascolto, poi parte il "sto pensando".
        Chime.done(router.routed)
        val context = pendingContext
        pendingContext = null
        val finished = handleQuestion(heard, context)
        answered++
        pendingTranslator?.let { (tag, name) ->
          pendingTranslator = null
          translatorLoop(tag, name)
          return
        }
        if (callStarted) {
          callStarted = false
          router.release()
          setPhase(Phase.IDLE, Lang.str(R.string.st_in_call))
          phone.awaitCallEnd()
          break
        }
        if (!store.conversationMode || finished) break
      }
    } catch (e: CancellationException) {
      throw e
    } catch (e: Throwable) {
      Log.e(TAG, "conversation", e)
      _ui.update { it.copy(error = e.message ?: e.toString()) }
    } finally {
      if (wakeJob?.isActive != true) {
        router.release()
        setPhase(Phase.IDLE, Lang.str(R.string.st_ready))
      }
    }
  }

  /** Risponde; restituisce true se la conversazione e' finita (Claude non aspetta risposta). */
  private suspend fun handleQuestion(question: String, context: String? = null): Boolean {
    setPhase(Phase.THINKING, Lang.str(R.string.st_thinking))
    currentPhoto = null
    val prompt = if (context != null) "[$context]\n$question" else question
    val rawAnswer =
        try {
          val where = runCatching { location.current()?.describe() }.getOrNull()
          brain.ask(prompt, toolbox.all(), where) { s -> _ui.update { it.copy(status = s) } }
        } catch (e: CancellationException) {
          throw e
        } catch (e: ChatApiException) {
          Log.e(TAG, "API error", e)
          if (store.isLocal) localError(e)
          else
              when (e.status) {
                401 -> Lang.str(R.string.err_api_key)
                429 -> Lang.str(R.string.err_rate)
                else -> Lang.str(R.string.err_api_status, e.status)
              }
        } catch (e: java.io.IOException) {
          if (store.isLocal) localError(e) else Lang.str(R.string.err_offline)
        } catch (e: Exception) {
          Log.e(TAG, "ask failed", e)
          Lang.str(R.string.err_wrong, e.message ?: "")
        }
    val finished = rawAnswer.contains(END_MARK, ignoreCase = true)
    val answer = rawAnswer.replace(END_MARK, "", ignoreCase = true).trim().ifEmpty { Lang.str(R.string.done_short) }
    _ui.update { it.copy(history = it.history + Exchange(question, answer, currentPhoto)) }
    // Quando la conversazione resta ferma, la memoria la rilegge e impara.
    digestJob?.cancel()
    digestJob = scope.launch {
      delay(IDLE_DIGEST_MS)
      brain.endIfIdle()
    }
    setPhase(Phase.SPEAKING, Lang.str(R.string.st_speaking))
    say(answer)
    return finished
  }

  /** Quello che gli strumenti usano per parlare, ascoltare e guardare. */
  private val voiceUi =
      object : VoiceUi {
        override suspend fun say(text: String) = this@Assistant.say(text)

        override suspend fun listen(timeoutMs: Long, language: String): String? {
          router.routeToGlasses()
          speaker.beep(router.routed)
          setPhase(Phase.LISTENING, Lang.str(R.string.st_listening))
          val heard =
              withTimeoutOrNull(timeoutMs) {
                listener.listenOnce(language) { p -> _ui.update { it.copy(partial = p) } }
              }
          _ui.update { it.copy(partial = "") }
          listener.cancel()
          setPhase(Phase.THINKING, Lang.str(R.string.st_thinking))
          return heard
        }

        override suspend fun look(): ByteArray? {
          say(Lang.str(R.string.say_looking))
          val jpeg = glasses.takePhotoJpeg()
          if (jpeg != null) currentPhoto = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size)
          return jpeg
        }

        override fun callStarted() {
          router.release()
          callStarted = true
        }

        override fun startTranslator(languageTag: String, languageName: String) {
          pendingTranslator = languageTag to languageName
        }
      }

  /**
   * Traduttore dal vivo: ascolta l'altra persona nella sua lingua e ti dice in italiano cosa
   * dice. Si esce con "stop" o dopo un po' di silenzio.
   */
  private suspend fun translatorLoop(tag: String, name: String) {
    var silent = 0
    try {
      while (silent < TRANSLATOR_SILENT_ROUNDS) {
        router.routeToGlasses()
        setPhase(Phase.LISTENING, Lang.str(R.string.st_translator, name))
        val heard = listener.listenOnce(tag) { p -> _ui.update { it.copy(partial = p) } }
        _ui.update { it.copy(partial = "") }
        if (heard == null) {
          silent++
          continue
        }
        silent = 0
        if (Toolbox.words(heard).any { it in Phrases.translatorStop }) break
        setPhase(Phase.THINKING, Lang.str(R.string.st_translating))
        val it =
            runCatching {
                  brain.quick(
                      "You are an interpreter. Translate what you are told into natural, spoken " +
                          "${Lang.englishName} (it is a speech transcription and may contain errors). " +
                          "Reply with the translation only.",
                      heard,
                  )
                }
                .getOrElse { Lang.str(R.string.err_translate) }
        _ui.update { s -> s.copy(history = s.history + Exchange("[$name] $heard", it)) }
        say(it)
      }
    } finally {
      say(Lang.str(R.string.say_translator_off))
    }
  }

  /**
   * Parla in qualita' "musica" (A2DP) invece che "telefonata" (SCO, 16 kHz mono): la voce
   * suona molto piu' naturale. Si stacca il microfono degli occhiali prima di parlare.
   */
  private suspend fun say(text: String) {
    if (router.otherBluetoothMedia() && router.routeToGlasses()) {
      // Auto o cuffie collegate: la voce "musica" uscirebbe li'. Parlo sul canale degli occhiali.
      speaker.speak(text, overCall = true)
      return
    }
    if (router.routed) {
      router.release()
      delay(SCO_RELEASE_MS)
    }
    speaker.speak(text, overCall = false)
  }


  /** "Hey Claude" come lo trascrive il riconoscimento di Meta (spesso in inglese). */
  private val WAKE_REGEX = Regex("^(hey|hei|ehi|ei|ok|okay)[ ,]+(claude|clod|claud|clode)$")

  /** "Hey Claude" detto da solo (al massimo una parola prima o dopo), non in mezzo a un discorso. */
  private fun isWakePhrase(text: String): Boolean {
    val words = text.lowercase().replace(Regex("[^\\p{L} ]"), " ").split(' ').filter { it.isNotBlank() }
    for (start in 0..minOf(1, words.size)) for (len in 2..2) {
      if (start + len > words.size) continue
      if (words.size - len > 1) continue
      if (WAKE_REGEX.matches(words.subList(start, start + len).joinToString(" "))) return true
    }
    return false
  }

  private fun isStopWord(text: String): Boolean {
    val t = text.lowercase().replace(Regex("[^\\p{L}\\p{N}' ]"), " ").replace(Regex("\\s+"), " ").trim()
    if (t in Phrases.stopPhrases) return true
    // "stop thanks", "annulla, niente", "basta così": short commands starting with a stop word.
    return t.split(' ').size <= 4 && Phrases.stopStarts.any { t == it || t.startsWith("$it ") }
  }

  private fun setPhase(phase: Phase, status: String) {
    if (phase == Phase.THINKING) Chime.startThinking(router.routed) else Chime.stopThinking()
    _ui.update { it.copy(phase = phase, status = status) }
  }

  private const val SCO_RELEASE_MS = 500L
  private const val TRANSLATOR_SILENT_ROUNDS = 6
}

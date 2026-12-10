package dev.martucc.raybanclaude

import android.app.Activity
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.util.Log
import androidx.exifinterface.media.ExifInterface
import com.meta.wearable.dat.camera.addCamera
import com.meta.wearable.dat.camera.removeCamera
import com.meta.wearable.dat.camera.types.PhotoData
import com.meta.wearable.dat.camera.types.StreamConfiguration
import com.meta.wearable.dat.camera.types.StreamState
import com.meta.wearable.dat.camera.types.VideoQuality
import com.meta.wearable.dat.core.Wearables
import com.meta.wearable.dat.core.selectors.AutoDeviceSelector
import com.meta.wearable.dat.core.session.DeviceSession
import com.meta.wearable.dat.core.session.DeviceSessionState
import com.meta.wearable.dat.core.types.Permission
import com.meta.wearable.dat.core.types.PermissionStatus
import com.meta.wearable.dat.core.types.RegistrationState
import com.meta.wearable.dat.speech.addSpeech
import com.meta.wearable.dat.speech.removeSpeech
import kotlinx.coroutines.async
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Tutto quello che riguarda gli occhiali tramite il Meta Wearables DAT SDK:
 * registrazione con l'app Meta AI, sessione col dispositivo e foto "al volo".
 *
 * La fotocamera NON resta accesa: quando Claude chiede di guardare, accendiamo lo stream,
 * scattiamo e spegniamo subito. Risparmia batteria e il LED privacy si accende solo quando serve.
 */
class GlassesManager(private val context: Context, private val scope: CoroutineScope) {

  private val prefs = context.getSharedPreferences("glasses", Context.MODE_PRIVATE)

  data class State(
      val registration: RegistrationState = RegistrationState.UNAVAILABLE,
      val hasDevice: Boolean = false,
      val session: DeviceSessionState = DeviceSessionState.IDLE,
      val cameraPermission: Boolean? = null,
      val lastError: String? = null,
  )

  private val _state = MutableStateFlow(State())
  val state: StateFlow<State> = _state.asStateFlow()

  // Lazy: AutoDeviceSelector richiede Wearables.initialize(), che avviene dopo i permessi
  // Bluetooth. Crearlo nel costruttore faceva crashare l'app all'avvio.
  private val selector by lazy { AutoDeviceSelector() }
  private var session: DeviceSession? = null
  private var sessionJobs = mutableListOf<Job>()
  private val cameraMutex = Mutex()
  private var started = false
  private var retryJob: Job? = null
  @Volatile private var lastDevices = 0

  /** Da chiamare dopo Wearables.initialize(). */
  fun start() {
    if (started) return
    started = true
    scope.launch {
      var previous: RegistrationState? = null
      Wearables.registrationState.collect { reg ->
        _state.value = _state.value.copy(registration = reg)
        when {
          // Just linked: the camera grant belongs to the new link, so ask for it right away.
          reg == RegistrationState.REGISTERED && previous == RegistrationState.REGISTERING -> {
            forgetCamera()
            askCameraPermission?.invoke()
          }
          reg == RegistrationState.REGISTERED -> if (lastDevices > 0) refreshCameraPermission()
          // Unlinked: Meta drops the camera grant with the link.
          reg == RegistrationState.AVAILABLE && previous == RegistrationState.REGISTERED -> forgetCamera()
        }
        previous = reg
      }
    }
    scope.launch {
      Wearables.devices.collect { devices ->
        lastDevices = devices.size
        _state.value = _state.value.copy(hasDevice = devices.isNotEmpty())
        // La sessione NON si apre qui: finche' e' aperta gli occhiali sono "occupati" dall'app
        // (touchpad, tasto foto/video e "Hey Meta" non rispondono). Si apre solo quando serve.
        if (devices.isEmpty()) stopSessionNow()
      }
    }
    scope.launch {
      Wearables.registrationErrorStream.collect { err -> setError("Registrazione: ${err.description}") }
    }
  }

  fun register(activity: Activity) = Wearables.startRegistration(activity)

  fun unregister(activity: Activity) = Wearables.startUnregistration(activity)

  /**
   * Chiede all'SDK lo stato del permesso fotocamera. Senza occhiali collegati l'SDK risponde
   * "non disponibile": in quel caso teniamo buono l'ultimo stato noto (salvato su disco), cosi'
   * l'app non richiede il permesso a ogni avvio.
   */
  suspend fun refreshCameraPermission() {
    if (!started) return
    if (_state.value.cameraPermission == null && prefs.getBoolean(KEY_CAM, false)) {
      _state.value = _state.value.copy(cameraPermission = true)
    }
    Wearables.checkPermissionStatus(Permission.CAMERA)
        .onSuccess { status ->
          when (status) {
            PermissionStatus.Granted -> rememberCamera(true)
            PermissionStatus.Denied -> if (lastDevices > 0) rememberCamera(false)
            else -> Unit
          }
        }
        .onFailure { error, _ -> Log.w(TAG, "checkPermission: ${error.description}") }
  }

  private fun rememberCamera(granted: Boolean) {
    prefs.edit().putBoolean(KEY_CAM, granted).apply()
    _state.value = _state.value.copy(cameraPermission = granted)
  }

  private fun forgetCamera() {
    prefs.edit().remove(KEY_CAM).apply()
    _state.value = _state.value.copy(cameraPermission = null)
  }

  fun onCameraPermissionResult(granted: Boolean) {
    rememberCamera(granted)
  }

  /** Richiesta permesso dall'app (la imposta MainActivity): usata quando serve davvero. */
  @Volatile var askCameraPermission: (() -> Unit)? = null

  /** Crea (o ricrea) la sessione col dispositivo se non ce n'e' una viva. */
  private fun ensureSession() {
    if (!started) return
    if (lastDevices == 0) return
    if (users == 0) return
    val current = session
    if (current != null && current.state.value !in TERMINAL_SESSION) return
    sessionJobs.forEach { it.cancel() }
    sessionJobs.clear()
    Wearables.createSession(selector)
        .onSuccess { created ->
          session = created
          sessionJobs +=
              scope.launch {
                created.state.collect { s ->
                  _state.value = _state.value.copy(session = s)
                  if (s == DeviceSessionState.STARTED) {
                    retryJob?.cancel()
                    // Errori di collegamento vecchi non servono piu'.
                    if (_state.value.lastError?.startsWith(CONNECT_PREFIX) == true) clearError()
                    refreshCameraPermission()
                  }
                  if (s in TERMINAL_SESSION && users > 0) scheduleRetry()
                }
              }
          sessionJobs +=
              scope.launch {
                created.errors.collect { e -> Log.w(TAG, "Sessione: ${e.description}") }
              }
          created.start()
        }
        .onFailure { error, _ ->
          // Succede spesso all'avvio: gli occhiali risultano visibili ma non ancora pronti.
          // Riproviamo da soli invece di mostrare un errore.
          Log.w(TAG, "createSession: ${error.description}")
          if (users > 0) scheduleRetry()
        }
  }

  private fun scheduleRetry() {
    if (retryJob?.isActive == true) return
    retryJob =
        scope.launch {
          var wait = 2_000L
          repeat(8) {
            delay(wait)
            if (lastDevices == 0 || users == 0) return@launch
            val s = session
            if (s != null && s.state.value !in TERMINAL_SESSION) return@launch
            session = null
            ensureSession()
            wait = (wait * 2).coerceAtMost(30_000L)
          }
        }
  }

  /**
   * Aspetta "Hey Claude" con il riconoscimento vocale che gira sugli occhiali (SDK Meta,
   * sperimentale): niente canale Bluetooth "chiamata", quindi musica e video restano in alta
   * qualita'. Restituisce true quando sente la frase, null se la funzione non e' disponibile
   * (occhiali non collegati, SDK che rifiuta, errore), false se viene interrotto.
   */
  suspend fun awaitWakeViaSpeech(matches: (String) -> Boolean): Boolean? {
    if (!started) return null
    val s = acquire() ?: return null
    try {
      return listenOnGlasses(s, matches)
    } finally {
      release()
    }
  }

  private suspend fun listenOnGlasses(s: DeviceSession, matches: (String) -> Boolean): Boolean? {
    val speech =
        s.addSpeech(com.meta.wearable.dat.speech.SpeechConfiguration())
            .fold({ it }, { e, _ ->
              Log.w(TAG, "addSpeech: ${e.description}")
              null
            }) ?: return null
    try {
      speech.start().errorOrNull()?.let {
        Log.w(TAG, "speech.start: $it")
        return null
      }
      return kotlinx.coroutines.coroutineScope {
        val heard = async {
          speech.transcriptions.first { r -> r != null && r.text.isNotBlank() && matches(r.text) }
          true
        }
        val failed = async {
          // Se il riconoscimento non parte, o si ferma da solo, torniamo al Bluetooth.
          val st = com.meta.wearable.dat.speech.types.SpeechState.STARTED
          withTimeoutOrNull(10_000) { speech.state.first { it == st } } ?: return@async null
          speech.state.first { it == com.meta.wearable.dat.speech.types.SpeechState.STOPPED }
          delay(500)
          null
        }
        val first = kotlinx.coroutines.selects.select<Boolean?> {
          heard.onAwait { it }
          failed.onAwait { it }
        }
        heard.cancel()
        failed.cancel()
        first
      }
    } finally {
      runCatching { speech.stop() }
      runCatching { s.removeSpeech() }
    }
  }

  // ---------------------------------------------------------------- Sessione su richiesta

  /** Quanti usi (foto, ascolto) stanno tenendo aperta la sessione adesso. */
  @Volatile private var users = 0
  private var idleStop: Job? = null

  /** Apre (o riusa) la sessione per un uso; va sempre chiuso con [release]. */
  private suspend fun acquire(): DeviceSession? {
    synchronized(this) {
      users++
      idleStop?.cancel()
    }
    val s = awaitSession()
    if (s == null) release()
    return s
  }

  /** Fine di un uso: se nessuno la usa piu', la sessione si chiude dopo poco e gli occhiali tornano liberi. */
  private fun release() {
    synchronized(this) {
      users = (users - 1).coerceAtLeast(0)
      if (users > 0) return
      idleStop?.cancel()
      idleStop =
          scope.launch {
            delay(IDLE_STOP_MS)
            if (users == 0) stopSessionNow()
          }
    }
  }

  private fun stopSessionNow() {
    retryJob?.cancel()
    val s = session ?: return
    session = null
    sessionJobs.forEach { it.cancel() }
    sessionJobs.clear()
    runCatching { s.stop() }.onFailure { Log.w(TAG, "stop", it) }
    _state.value = _state.value.copy(session = DeviceSessionState.IDLE)
  }

  /** Aspetta che gli occhiali siano pronti (se ci sono) prima di arrendersi. */
  private suspend fun awaitSession(): DeviceSession? {
    withTimeoutOrNull(8_000) { while (lastDevices == 0) delay(200) } ?: return null
    ensureSession()
    val deadline = System.currentTimeMillis() + SESSION_TIMEOUT_MS
    while (System.currentTimeMillis() < deadline) {
      val s = session
      if (s != null && s.state.value == DeviceSessionState.STARTED) return s
      if (s == null || s.state.value in TERMINAL_SESSION) {
        session = null
        ensureSession()
      }
      delay(300)
    }
    return null
  }

  fun clearError() {
    _state.value = _state.value.copy(lastError = null)
  }

  /**
   * Scatta una foto dagli occhiali e la restituisce come JPEG ridimensionato (lato lungo max
   * 1568px, la dimensione che Claude usa senza ridimensionare). Null se qualcosa va storto; il
   * motivo finisce in [State.lastError].
   */
  suspend fun takePhotoJpeg(): ByteArray? =
      cameraMutex.withLock {
        if (!started) {
          setError(Lang.str(R.string.err_glasses_bt_perm))
          return null
        }
        val s = acquire()
        if (s == null) {
          setError(Lang.str(R.string.err_glasses_connect, CONNECT_PREFIX))
          return null
        }
        try {
          return shoot(s)
        } finally {
          release()
        }
      }

  private suspend fun shoot(s: DeviceSession): ByteArray? {
        if (_state.value.cameraPermission != true) refreshCameraPermission()
        if (_state.value.cameraPermission == false) {
          // Negato davvero: apri la richiesta di Meta AI una volta sola, poi riprova lui.
          askCameraPermission?.invoke()
          setError(Lang.str(R.string.err_glasses_cam_perm))
          return null
        }

        val camera =
            s.addCamera(StreamConfiguration(videoQuality = VideoQuality.HIGH, frameRate = 15))
                .fold(
                    { it },
                    { error, _ ->
                      if (error.description.contains("permission", ignoreCase = true)) {
                        rememberCamera(false)
                        askCameraPermission?.invoke()
                      }
                      setError("Fotocamera: ${error.description}")
                      null
                    },
                ) ?: return null

        try {
          val stream = camera.stream
          val startError = stream.start().errorOrNull()
          if (startError != null) {
            setError("Stream: ${startError.description}")
            return null
          }
          val streaming =
              withTimeoutOrNull(STREAM_TIMEOUT_MS) {
                stream.state.first { it == StreamState.STREAMING }
              }
          if (streaming == null) {
            setError(Lang.str(R.string.err_glasses_cam_start))
            return null
          }
          // Lascia stabilizzare esposizione e messa a fuoco.
          delay(WARMUP_MS)
          val photo =
              stream
                  .capturePhoto()
                  .fold(
                      { it },
                      { error, _ ->
                        setError("Scatto fallito: ${error.description}")
                        null
                      },
                  ) ?: return null
          return withContext(Dispatchers.Default) { toJpeg(photo) }
        } finally {
          runCatching { camera.stop() }
          runCatching { s.removeCamera() }
        }
      }

  private fun toJpeg(photo: PhotoData): ByteArray? {
    val bitmap =
        when (photo) {
          is PhotoData.Bitmap -> photo.bitmap
          is PhotoData.HEIC -> {
            val buf = photo.data.duplicate().apply { rewind() }
            val bytes = ByteArray(buf.remaining()).also { buf.get(it) }
            val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
            rotateByExif(decoded, bytes)
          }
        }
    val scaled = scaleDown(bitmap, MAX_EDGE)
    return ByteArrayOutputStream().use { out ->
      scaled.compress(Bitmap.CompressFormat.JPEG, 85, out)
      out.toByteArray()
    }
  }

  private fun rotateByExif(bitmap: Bitmap, bytes: ByteArray): Bitmap {
    val orientation =
        runCatching {
              ByteArrayInputStream(bytes).use {
                ExifInterface(it)
                    .getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
              }
            }
            .getOrDefault(ExifInterface.ORIENTATION_NORMAL)
    val degrees =
        when (orientation) {
          ExifInterface.ORIENTATION_ROTATE_90 -> 90f
          ExifInterface.ORIENTATION_ROTATE_180 -> 180f
          ExifInterface.ORIENTATION_ROTATE_270 -> 270f
          else -> return bitmap
        }
    val m = Matrix().apply { postRotate(degrees) }
    return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, m, true)
  }

  private fun scaleDown(bitmap: Bitmap, maxEdge: Int): Bitmap {
    val longEdge = maxOf(bitmap.width, bitmap.height)
    if (longEdge <= maxEdge) return bitmap
    val ratio = maxEdge.toFloat() / longEdge
    return Bitmap.createScaledBitmap(
        bitmap,
        (bitmap.width * ratio).toInt(),
        (bitmap.height * ratio).toInt(),
        true,
    )
  }

  private fun setError(msg: String) {
    Log.w(TAG, msg)
    _state.value = _state.value.copy(lastError = msg)
  }

  companion object {
    private const val TAG = "GlassesManager"
    private const val SESSION_TIMEOUT_MS = 10_000L
    private const val STREAM_TIMEOUT_MS = 10_000L
    private const val WARMUP_MS = 600L
    /** Dopo l'ultimo uso la sessione resta aperta ancora un po' (foto di fila), poi gli occhiali tornano liberi. */
    private const val IDLE_STOP_MS = 20_000L
    private const val MAX_EDGE = 1568
    private const val KEY_CAM = "camera_granted"
    private val CONNECT_PREFIX get() = Lang.str(R.string.err_glasses_connect_prefix)
    private val TERMINAL_SESSION = setOf(DeviceSessionState.STOPPING, DeviceSessionState.STOPPED)
  }
}

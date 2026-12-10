package dev.martucc.raybanclaude

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Impostazioni dell'app. La chiave API OpenRouter e' cifrata con AES-256-GCM usando una chiave
 * generata nell'Android Keystore (hardware-backed sui telefoni recenti), quindi non esce mai in chiaro dal
 * telefono e non finisce nei backup (allowBackup=false).
 */
class SecureStore(context: Context) {
  private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

  var apiKey: String?
    get() = getSecret(KEY_API)
    set(value) = putSecret(KEY_API, value)

  /** Chiave ElevenLabs (opzionale): se c'e', la voce di Claude usa ElevenLabs. */
  var elevenKey: String?
    get() = getSecret(KEY_ELEVEN)
    set(value) = putSecret(KEY_ELEVEN, value)

  var elevenVoiceId: String
    get() = prefs.getString(KEY_ELEVEN_VOICE, DEFAULT_ELEVEN_VOICE) ?: DEFAULT_ELEVEN_VOICE
    set(value) =
        prefs.edit().putString(KEY_ELEVEN_VOICE, value.trim().ifEmpty { DEFAULT_ELEVEN_VOICE }).apply()

  /** Nome della voce Android scelta (null = predefinita del motore). */
  var androidVoice: String?
    get() = prefs.getString(KEY_ANDROID_VOICE, null)
    set(value) = prefs.edit().putString(KEY_ANDROID_VOICE, value).apply()

  /** "Hey Claude" sempre in ascolto. */
  var wakeWordEnabled: Boolean
    get() = prefs.getBoolean(KEY_WAKE, false)
    set(value) = prefs.edit().putBoolean(KEY_WAKE, value).apply()

  private fun getSecret(key: String): String? =
      prefs.getString(key, null)?.let { runCatching { decrypt(it) }.getOrNull() }

  private fun putSecret(key: String, value: String?) {
    prefs
        .edit()
        .apply { if (value.isNullOrBlank()) remove(key) else putString(key, encrypt(value.trim())) }
        .apply()
  }

  /** "openrouter" (Claude, predefinito) oppure "openai" (server compatibile OpenAI: Ollama, LM Studio...). */
  var provider: String
    get() = prefs.getString(KEY_PROVIDER, null)?.takeIf { it == PROVIDER_OPENAI } ?: PROVIDER_OPENROUTER
    set(value) = prefs.edit().putString(KEY_PROVIDER, value).apply()

  val isLocal: Boolean
    get() = provider == PROVIDER_OPENAI

  /** Indirizzo base del server compatibile OpenAI, es. http://192.168.1.10:11434/v1 */
  var localUrl: String
    get() = prefs.getString(KEY_LOCAL_URL, "") ?: ""
    set(value) = prefs.edit().putString(KEY_LOCAL_URL, value.trim()).apply()

  var localModel: String
    get() = prefs.getString(KEY_LOCAL_MODEL, "") ?: ""
    set(value) = prefs.edit().putString(KEY_LOCAL_MODEL, value.trim()).apply()

  /** Chiave del server locale (facoltativa: Ollama non la chiede). */
  var localKey: String?
    get() = getSecret(KEY_LOCAL_KEY)
    set(value) = putSecret(KEY_LOCAL_KEY, value)

  /** Pronto a rispondere: chiave OpenRouter, oppure indirizzo e modello del server locale. */
  val isConfigured: Boolean
    get() = if (isLocal) localUrl.isNotBlank() && localModel.isNotBlank() else apiKey != null

  /** Modello OpenRouter ("autore/modello"); i vecchi ID Anthropic senza "/" tornano al predefinito. */
  var model: String
    get() = prefs.getString(KEY_MODEL, null)?.takeIf { '/' in it } ?: DEFAULT_MODEL
    set(value) = prefs.edit().putString(KEY_MODEL, value.trim().ifEmpty { DEFAULT_MODEL }).apply()

  /** low / medium / high: per un assistente vocale conta la velocita', default low. */
  var effort: String
    get() = prefs.getString(KEY_EFFORT, "low") ?: "low"
    set(value) = prefs.edit().putString(KEY_EFFORT, value).apply()

  /** Dopo la risposta riascolta subito, cosi' si parla a ruota libera senza toccare nulla. */
  var conversationMode: Boolean
    get() = prefs.getBoolean(KEY_CONVO, true)
    set(value) = prefs.edit().putBoolean(KEY_CONVO, value).apply()

  /** Motore voce: "piper" (neurale sul telefono, gratis), "android", "eleven". */
  var voiceEngine: String
    get() = prefs.getString(KEY_ENGINE, ENGINE_PIPER) ?: ENGINE_PIPER
    set(value) = prefs.edit().putString(KEY_ENGINE, value).apply()

  /** Voce Piper scelta. */
  var piperVoice: String
    get() = prefs.getString(KEY_PIPER, NeuralVoice.DEFAULT) ?: NeuralVoice.DEFAULT
    set(value) = prefs.edit().putString(KEY_PIPER, value).apply()

  /** "Hey Claude" con la musica: "telefono" (mic del telefono), "occhiali" (musica in qualita' chiamata), "off". */
  var musicWake: String
    get() = prefs.getString(KEY_MUSIC_WAKE, MUSIC_WAKE_PHONE) ?: MUSIC_WAKE_PHONE
    set(value) = prefs.edit().putString(KEY_MUSIC_WAKE, value).apply()

  /** "Hey Claude" con il riconoscimento vocale degli occhiali (SDK Meta, sperimentale). */
  var metaSpeech: Boolean
    get() = prefs.getBoolean(KEY_META_SPEECH, false)
    set(value) = prefs.edit().putBoolean(KEY_META_SPEECH, value).apply()

  /** Chiave API di Cartesia (cifrata come le altre). */
  var cartesiaKey: String?
    get() = getSecret(KEY_CARTESIA)
    set(value) = putSecret(KEY_CARTESIA, value)

  var cartesiaVoiceId: String?
    get() = prefs.getString(KEY_CARTESIA_VOICE, null)
    set(value) = prefs.edit().putString(KEY_CARTESIA_VOICE, value).apply()

  var cartesiaVoiceName: String?
    get() = prefs.getString(KEY_CARTESIA_VOICE_NAME, null)
    set(value) = prefs.edit().putString(KEY_CARTESIA_VOICE_NAME, value).apply()

  /** Stile del suono di attivazione (vedi Chime.STYLES). */
  var chimeStyle: String
    get() = prefs.getString(KEY_CHIME, null)?.takeIf { id -> Chime.STYLES.any { it.id == id } } ?: Chime.DEFAULT
    set(value) = prefs.edit().putString(KEY_CHIME, value).apply()

  /**
   * Come ascolto quando non c'e' musica: "tocco" = microfono del telefono + tocco sugli occhiali
   * (gli occhiali restano liberi per foto e video), "sempre" = microfono degli occhiali sempre
   * aperto (canale "chiamata": Meta blocca i video finche' e' aperto).
   */
  var idleListen: String
    get() = prefs.getString("idle_listen", null)?.takeIf { it == "tocco" || it == "sempre" } ?: "tocco"
    set(value) = prefs.edit().putString("idle_listen", value).apply()

  /** Sensibilita' di "Hey Claude": bassa, normale, alta. */
  var wakeSensitivity: String
    get() = prefs.getString("wake_sensitivity", null)?.takeIf { it in listOf("bassa", "normale", "alta") } ?: "normale"
    set(value) = prefs.edit().putString("wake_sensitivity", value).apply()

  /** Legge ad alta voce negli occhiali i messaggi che arrivano (WhatsApp, SMS...). */
  var readMessages: Boolean
    get() = prefs.getBoolean(KEY_READ_MSG, true)
    set(value) = prefs.edit().putBoolean(KEY_READ_MSG, value).apply()

  private fun secretKey(): SecretKey {
    val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
    (ks.getEntry(ALIAS, null) as? KeyStore.SecretKeyEntry)?.let {
      return it.secretKey
    }
    val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
    gen.init(
        KeyGenParameterSpec.Builder(
                ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
    )
    return gen.generateKey()
  }

  private fun encrypt(plain: String): String {
    val cipher = Cipher.getInstance(TRANSFORMATION)
    cipher.init(Cipher.ENCRYPT_MODE, secretKey())
    val iv = cipher.iv
    val ct = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
    return Base64.encodeToString(iv + ct, Base64.NO_WRAP)
  }

  private fun decrypt(stored: String): String {
    val raw = Base64.decode(stored, Base64.NO_WRAP)
    val iv = raw.copyOfRange(0, 12)
    val ct = raw.copyOfRange(12, raw.size)
    val cipher = Cipher.getInstance(TRANSFORMATION)
    cipher.init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(128, iv))
    return String(cipher.doFinal(ct), Charsets.UTF_8)
  }

  companion object {
    const val DEFAULT_MODEL = "anthropic/claude-opus-5.5"
    // Voce maschile calda multilingue della libreria ElevenLabs; cambiabile nelle impostazioni.
    const val DEFAULT_ELEVEN_VOICE = "JBFqnCBsd6RMkjVDRZzb"
    private const val ALIAS = "raybanclaude_api_key"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    // Chiave nuova: una vecchia chiave Anthropic salvata non vale per OpenRouter.
    private const val KEY_API = "openrouter_key_enc"
    private const val KEY_MODEL = "model"
    private const val KEY_PROVIDER = "provider"
    private const val KEY_LOCAL_URL = "local_url"
    private const val KEY_LOCAL_MODEL = "local_model"
    private const val KEY_LOCAL_KEY = "local_key_enc"
    const val PROVIDER_OPENROUTER = "openrouter"
    const val PROVIDER_OPENAI = "openai"
    private const val KEY_EFFORT = "effort"
    private const val KEY_CONVO = "conversation_mode"
    private const val KEY_ELEVEN = "eleven_key_enc"
    private const val KEY_ELEVEN_VOICE = "eleven_voice"
    private const val KEY_ANDROID_VOICE = "android_voice"
    private const val KEY_WAKE = "wake_word"
    private const val KEY_READ_MSG = "read_messages"
    private const val KEY_ENGINE = "voice_engine"
    private const val KEY_MUSIC_WAKE = "music_wake"
    private const val KEY_CHIME = "chime_style"
    private const val KEY_META_SPEECH = "meta_speech"
    private const val KEY_CARTESIA = "cartesia_key_enc"
    private const val KEY_CARTESIA_VOICE = "cartesia_voice"
    private const val KEY_CARTESIA_VOICE_NAME = "cartesia_voice_name"
    const val MUSIC_WAKE_PHONE = "telefono"
    const val MUSIC_WAKE_GLASSES = "occhiali"
    const val MUSIC_WAKE_OFF = "off"
    private const val KEY_PIPER = "piper_voice"
    const val ENGINE_PIPER = "piper"
    const val ENGINE_ANDROID = "android"
    const val ENGINE_ELEVEN = "eleven"
    const val ENGINE_CARTESIA = "cartesia"
  }
}

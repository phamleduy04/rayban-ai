package dev.martucc.raybanclaude.ui

import dev.martucc.raybanclaude.R
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.meta.wearable.dat.core.session.DeviceSessionState
import com.meta.wearable.dat.core.types.RegistrationState
import dev.martucc.raybanclaude.Assistant
import dev.martucc.raybanclaude.BuildConfig
import dev.martucc.raybanclaude.GlassesManager
import dev.martucc.raybanclaude.NeuralVoice
import dev.martucc.raybanclaude.OpenRouterModels
import dev.martucc.raybanclaude.SecureStore

/** Applica le impostazioni cambiando un solo campo alla volta. */
private fun apply(
    ui: Assistant.UiState,
    apiKey: String? = null,
    elevenKey: String? = null,
    clearEleven: Boolean = false,
    elevenVoiceId: String = ui.elevenVoiceId,
    androidVoice: String? = ui.androidVoice,
    model: String = ui.model,
    effort: String = ui.effort,
    conversationMode: Boolean = ui.conversationMode,
) =
    Assistant.saveSettings(
        apiKey = apiKey,
        elevenKey = elevenKey,
        clearEleven = clearEleven,
        elevenVoiceId = elevenVoiceId,
        androidVoice = androidVoice,
        model = model,
        effort = effort,
        conversationMode = conversationMode,
    )

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    ui: Assistant.UiState,
    glasses: GlassesManager.State,
    contentPadding: PaddingValues,
    onRegister: () -> Unit,
    onUnregister: () -> Unit,
    onRequestCamera: () -> Unit,
) {
  Column(
      Modifier.fillMaxSize()
          .verticalScroll(rememberScrollState())
          .padding(top = contentPadding.calculateTopPadding(), bottom = contentPadding.calculateBottomPadding())
          .padding(horizontal = 20.dp, vertical = 8.dp),
      verticalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    Text(stringResource(R.string.tab_settings), style = MaterialTheme.typography.displaySmall, modifier = Modifier.padding(top = 8.dp, bottom = 8.dp))

    // ---------------------------------------------------------------- Occhiali
    SectionLabel(stringResource(R.string.sec_glasses))
    GlassesPanel(glasses, onRegister, onUnregister, onRequestCamera)

    // ---------------------------------------------------------------- Mani libere
    SectionLabel(stringResource(R.string.sec_handsfree))
    Panel {
      ToggleRow(
          "\"Hey Claude\"",
          when {
            ui.modelDownload != null -> stringResource(R.string.set_wake_downloading, ui.modelDownload)
            ui.wakeEnabled -> stringResource(R.string.set_wake_on)
            else -> stringResource(R.string.set_wake_off)
          },
          ui.wakeEnabled,
          Assistant::setWakeEnabled,
      )
      Divider()
      Text(stringResource(R.string.set_idle_title), style = MaterialTheme.typography.titleSmall)
      Text(
          if (ui.idleListen == "tocco")
              stringResource(R.string.set_idle_tap)
          else
              stringResource(R.string.set_idle_always),
          style = MaterialTheme.typography.bodySmall,
          color = Palette.TextDim,
      )
      Spacer(Modifier.height(8.dp))
      Segmented(listOf("tocco" to stringResource(R.string.set_idle_tap_opt), "sempre" to stringResource(R.string.set_idle_always_opt)), ui.idleListen, Assistant::setIdleListen)
      Divider()
      Text(stringResource(R.string.set_sens_title), style = MaterialTheme.typography.titleSmall)
      Text(
          when (ui.wakeSensitivity) {
            "bassa" -> stringResource(R.string.set_sens_low)
            "alta" -> stringResource(R.string.set_sens_high)
            else -> stringResource(R.string.set_sens_normal)
          },
          style = MaterialTheme.typography.bodySmall,
          color = Palette.TextDim,
      )
      Spacer(Modifier.height(8.dp))
      Segmented(listOf("bassa" to stringResource(R.string.opt_low), "normale" to stringResource(R.string.opt_normal), "alta" to stringResource(R.string.opt_high)), ui.wakeSensitivity, Assistant::setWakeSensitivity)
      Divider()
      ToggleRow(
          stringResource(R.string.set_meta_title),
          stringResource(R.string.set_meta_sub),
          ui.metaSpeech,
          Assistant::setMetaSpeech,
      )
      run {
      Divider()
      Text(stringResource(R.string.set_music_title), style = MaterialTheme.typography.titleSmall)
      Text(
          when (ui.musicWake) {
            SecureStore.MUSIC_WAKE_PHONE ->
                stringResource(R.string.set_music_phone)
            SecureStore.MUSIC_WAKE_GLASSES ->
                stringResource(R.string.set_music_glasses)
            else -> stringResource(R.string.set_music_off)
          },
          style = MaterialTheme.typography.bodySmall,
          color = Palette.TextDim,
      )
      Spacer(Modifier.height(8.dp))
      Segmented(
          listOf(
              SecureStore.MUSIC_WAKE_PHONE to stringResource(R.string.opt_phone),
              SecureStore.MUSIC_WAKE_GLASSES to stringResource(R.string.opt_glasses_compressed),
              SecureStore.MUSIC_WAKE_OFF to stringResource(R.string.opt_off),
          ),
          ui.musicWake,
          Assistant::setMusicWake,
      )
      }
      Divider()
      ToggleRow(
          stringResource(R.string.set_read_msgs),
          stringResource(R.string.set_read_msgs_sub),
          ui.readMessages,
          Assistant::setReadMessages,
      )
      Divider()
      ToggleRow(
          stringResource(R.string.set_convo),
          stringResource(R.string.set_convo_sub),
          ui.conversationMode,
      ) {
        apply(ui, conversationMode = it)
      }
    }

    // ---------------------------------------------------------------- Voce
    SectionLabel(stringResource(R.string.sec_voice))
    VoicePanel(ui)
    Spacer(Modifier.height(12.dp))
    CartesiaPanel(ui)

    // ---------------------------------------------------------------- Salute
    SectionLabel(stringResource(R.string.sec_health))
    HealthPanel(ui.health)

    // ---------------------------------------------------------------- Suono
    SectionLabel(stringResource(R.string.sec_sounds))
    Panel {
      Text(
          stringResource(R.string.set_sounds_sub),
          style = MaterialTheme.typography.bodySmall,
          color = Palette.TextDim,
      )
      Spacer(Modifier.height(10.dp))
      FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        dev.martucc.raybanclaude.Chime.STYLES.forEach { st ->
          val on = ui.chimeStyle == st.id
          Text(
              if (st.id == "nessuno") stringResource(R.string.chime_none) else st.label,
              Modifier.clip(RoundedCornerShape(50))
                  .background(if (on) Palette.Clay.copy(alpha = 0.2f) else Palette.Bg)
                  .border(1.dp, if (on) Palette.Clay else Palette.Stroke, RoundedCornerShape(50))
                  .clickable { Assistant.setChimeStyle(st.id) }
                  .padding(horizontal = 16.dp, vertical = 9.dp),
              style = MaterialTheme.typography.labelLarge,
          )
        }
      }
    }

    // ---------------------------------------------------------------- Claude
    SectionLabel(stringResource(R.string.sec_brain))
    Panel {
      Text(stringResource(R.string.set_provider), style = MaterialTheme.typography.titleSmall)
      Spacer(Modifier.height(8.dp))
      Segmented(
          listOf(
              SecureStore.PROVIDER_OPENROUTER to stringResource(R.string.set_provider_claude),
              SecureStore.PROVIDER_OPENAI to stringResource(R.string.set_provider_local),
          ),
          ui.provider,
          Assistant::setProvider,
      )
      Divider()
      if (ui.provider == SecureStore.PROVIDER_OPENAI) {
        LocalServerPanel(ui)
      } else {
        var key by remember { mutableStateOf("") }
        Text(stringResource(R.string.set_api_key), style = MaterialTheme.typography.titleSmall)
        Text(
            if (ui.hasApiKey) stringResource(R.string.set_api_key_saved) else stringResource(R.string.set_api_key_needed),
            style = MaterialTheme.typography.bodySmall,
            color = if (ui.hasApiKey) Palette.Good else Palette.Warn,
        )
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
          OutlinedTextField(
              value = key,
              onValueChange = { key = it },
              placeholder = { Text(if (ui.hasApiKey) stringResource(R.string.set_replace_key) else "sk-or-…") },
              singleLine = true,
              visualTransformation = PasswordVisualTransformation(),
              shape = RoundedCornerShape(14.dp),
              modifier = Modifier.weight(1f),
          )
          Spacer(Modifier.width(8.dp))
          Button(
              onClick = {
                apply(ui, apiKey = key.trim())
                key = ""
              },
              enabled = key.isNotBlank(),
          ) {
            Text(stringResource(R.string.action_save))
          }
        }
        Divider()
        Text(stringResource(R.string.set_model), style = MaterialTheme.typography.titleSmall)
        Spacer(Modifier.height(8.dp))
        Segmented(
            listOf("anthropic/claude-opus-5.5" to "Opus", "anthropic/claude-sonnet-5.5" to "Sonnet", "anthropic/claude-haiku-5.5" to "Haiku"),
            ui.model,
        ) {
          apply(ui, model = it)
        }
        Spacer(Modifier.height(10.dp))
        ModelPicker(ui)
        Spacer(Modifier.height(14.dp))
        Text(stringResource(R.string.set_effort), style = MaterialTheme.typography.titleSmall)
        Text(stringResource(R.string.set_effort_sub), style = MaterialTheme.typography.bodySmall, color = Palette.TextDim)
        Spacer(Modifier.height(8.dp))
        Segmented(listOf("low" to stringResource(R.string.opt_fast), "medium" to stringResource(R.string.opt_medium), "high" to stringResource(R.string.opt_deep)), ui.effort) { apply(ui, effort = it) }
      }
    }

    // ---------------------------------------------------------------- Permessi
    SectionLabel(stringResource(R.string.sec_permissions))
    ExtrasCard(showAll = true)

    // ---------------------------------------------------------------- Lingua e aiuto
    SectionLabel(stringResource(R.string.sec_help))
    HelpPanel()

    Text(
        stringResource(R.string.set_footer, BuildConfig.VERSION_NAME),
        style = MaterialTheme.typography.bodySmall,
        color = Palette.TextFaint,
        modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp),
    )
  }
}

/** Server compatibile OpenAI (Ollama, LM Studio, llama.cpp...): indirizzo, modello, chiave facoltativa. */
/** ID OpenRouter completo: autore/modello, senza spazi. */
private val MODEL_ID = Regex("[^\\s/]+/[^\\s/]+")

/** Un modello OpenRouter qualsiasi: cerca nel catalogo oppure scrivi l'ID a mano. */
@Composable
private fun ModelPicker(ui: Assistant.UiState) {
  var query by remember(ui.model) { mutableStateOf(ui.model) }
  // null finche' il catalogo non arriva (o se non si scarica): allora si accetta qualsiasi ID.
  var models by remember { mutableStateOf<List<OpenRouterModels.Model>?>(null) }
  LaunchedEffect(Unit) { models = Assistant.loadModels() }
  val typed = query.trim()
  val matches = if (typed == ui.model) emptyList() else OpenRouterModels.filter(models.orEmpty(), typed).take(8)
  val complete = MODEL_ID.matches(typed)
  // Gli alias (es. ~anthropic/claude-opus-latest) non sono nel catalogo: avviso, non blocco.
  val unknown = complete && typed != ui.model && models?.none { it.id == typed } == true

  Text(stringResource(R.string.set_model_other), style = MaterialTheme.typography.bodySmall, color = Palette.TextDim)
  Spacer(Modifier.height(6.dp))
  Row(verticalAlignment = Alignment.CenterVertically) {
    OutlinedTextField(
        value = query,
        onValueChange = { query = it },
        placeholder = { Text(stringResource(R.string.set_model_search)) },
        singleLine = true,
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.weight(1f),
    )
    Spacer(Modifier.width(8.dp))
    // Un ID scritto a mano (deve avere la forma autore/modello).
    Button(onClick = { apply(ui, model = typed) }, enabled = typed != ui.model && complete) {
      Text(stringResource(R.string.action_save))
    }
  }
  if (unknown) {
    Text(stringResource(R.string.set_model_unknown), style = MaterialTheme.typography.bodySmall, color = Palette.Warn)
  }
  matches.forEach { m ->
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { apply(ui, model = m.id) }.padding(horizontal = 6.dp, vertical = 8.dp)
    ) {
      Text(m.name, style = MaterialTheme.typography.bodyMedium)
      Text(
          if (m.vision) m.id else "${m.id} · ${stringResource(R.string.set_model_no_vision)}",
          style = MaterialTheme.typography.bodySmall,
          color = Palette.TextDim,
      )
    }
  }
}

@Composable
private fun LocalServerPanel(ui: Assistant.UiState) {
  var url by remember(ui.localUrl) { mutableStateOf(ui.localUrl) }
  var model by remember(ui.localModel) { mutableStateOf(ui.localModel) }
  var key by remember { mutableStateOf("") }
  var testing by remember { mutableStateOf(false) }
  var result by remember { mutableStateOf<Pair<Boolean, String>?>(null) }
  val changed = url.trim() != ui.localUrl || model.trim() != ui.localModel || key.isNotBlank()

  Text(stringResource(R.string.set_local_sub), style = MaterialTheme.typography.bodySmall, color = Palette.TextDim)
  Spacer(Modifier.height(10.dp))
  OutlinedTextField(
      value = url,
      onValueChange = { url = it },
      label = { Text(stringResource(R.string.set_local_url)) },
      placeholder = { Text("http://192.168.1.10:11434/v1") },
      singleLine = true,
      shape = RoundedCornerShape(14.dp),
      modifier = Modifier.fillMaxWidth(),
  )
  Spacer(Modifier.height(8.dp))
  OutlinedTextField(
      value = model,
      onValueChange = { model = it },
      label = { Text(stringResource(R.string.set_local_model)) },
      placeholder = { Text("gemma4:26b") },
      singleLine = true,
      shape = RoundedCornerShape(14.dp),
      modifier = Modifier.fillMaxWidth(),
  )
  Spacer(Modifier.height(8.dp))
  OutlinedTextField(
      value = key,
      onValueChange = { key = it },
      label = { Text(stringResource(R.string.set_local_key)) },
      placeholder = { Text(if (ui.hasLocalKey) stringResource(R.string.set_replace_key) else stringResource(R.string.set_local_key_hint)) },
      singleLine = true,
      visualTransformation = PasswordVisualTransformation(),
      shape = RoundedCornerShape(14.dp),
      modifier = Modifier.fillMaxWidth(),
  )
  Spacer(Modifier.height(10.dp))
  Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    Button(
        onClick = {
          Assistant.saveLocal(url, model, key.trim().ifEmpty { null })
          key = ""
          result = null
        },
        enabled = changed && url.isNotBlank() && model.isNotBlank(),
    ) {
      Text(stringResource(R.string.action_save))
    }
    OutlinedButton(
        onClick = {
          testing = true
          result = null
          Assistant.testLocal { ok, msg ->
            testing = false
            result = ok to msg
          }
        },
        enabled = !testing && !changed && ui.ready,
    ) {
      Text(if (testing) stringResource(R.string.set_local_testing) else stringResource(R.string.set_local_test))
    }
    if (ui.hasLocalKey) {
      TextButton(onClick = { Assistant.saveLocal(url, model, "") }) { Text(stringResource(R.string.set_local_key_clear)) }
    }
  }
  result?.let { (ok, msg) ->
    Spacer(Modifier.height(6.dp))
    Text(msg, style = MaterialTheme.typography.bodySmall, color = if (ok) Palette.Good else Palette.Warn)
  }
  Spacer(Modifier.height(10.dp))
  Text(stringResource(R.string.set_local_limits), style = MaterialTheme.typography.bodySmall, color = Palette.TextFaint)
}

@Composable
private fun Divider() = HorizontalDivider(Modifier.padding(vertical = 12.dp), color = Palette.Stroke)

@Composable
private fun ToggleRow(title: String, subtitle: String, checked: Boolean, onChange: (Boolean) -> Unit) {
  Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
    Column(Modifier.weight(1f)) {
      Text(title, style = MaterialTheme.typography.titleSmall)
      Text(subtitle, style = MaterialTheme.typography.bodySmall, color = Palette.TextDim)
    }
    Switch(
        checked = checked,
        onCheckedChange = onChange,
        colors =
            SwitchDefaults.colors(
                checkedTrackColor = Palette.Clay,
                checkedThumbColor = Color.White,
                uncheckedTrackColor = Palette.Bg,
                uncheckedBorderColor = Palette.Stroke,
                uncheckedThumbColor = Palette.TextFaint,
            ),
    )
  }
}

@Composable
private fun Segmented(options: List<Pair<String, String>>, selected: String, onSelect: (String) -> Unit) {
  Row(
      Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Palette.Bg).padding(4.dp),
      horizontalArrangement = Arrangement.spacedBy(4.dp),
  ) {
    options.forEach { (id, label) ->
      val on = id == selected
      Box(
          Modifier.weight(1f)
              .clip(RoundedCornerShape(10.dp))
              .background(if (on) Palette.SurfaceHigh else Color.Transparent)
              .border(1.dp, if (on) Palette.Clay.copy(alpha = 0.5f) else Color.Transparent, RoundedCornerShape(10.dp))
              .clickable { onSelect(id) }
              .padding(vertical = 10.dp),
          contentAlignment = Alignment.Center,
      ) {
        Text(label, style = MaterialTheme.typography.labelLarge, color = if (on) Palette.Text else Palette.TextDim)
      }
    }
  }
}

@Composable
private fun HealthPanel(health: Int) {
  Panel {
    val (label, color) =
        when (health) {
          3 -> stringResource(R.string.health_connected) to Palette.Good
          2 -> stringResource(R.string.health_not_connected) to Palette.Warn
          1 -> stringResource(R.string.health_install) to Palette.Warn
          else -> stringResource(R.string.health_unavailable) to Palette.TextDim
        }
    Row(verticalAlignment = Alignment.CenterVertically) {
      Box(Modifier.size(10.dp).clip(CircleShape).background(color))
      Spacer(Modifier.width(10.dp))
      Column(Modifier.weight(1f)) {
        Text("Health Connect", style = MaterialTheme.typography.titleSmall)
        Text(label, style = MaterialTheme.typography.bodySmall, color = Palette.TextDim)
      }
    }
    Spacer(Modifier.height(8.dp))
    Text(
        stringResource(R.string.health_sub),
        style = MaterialTheme.typography.bodySmall,
        color = Palette.TextDim,
    )
    if (health > 0) {
      Spacer(Modifier.height(12.dp))
      Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (health == 3) {
          OutlinedButton(onClick = Assistant::connectHealth) { Text(stringResource(R.string.health_add_perms)) }
          OutlinedButton(onClick = Assistant::openHealthSettings) { Text(stringResource(R.string.action_manage)) }
        } else {
          Button(onClick = Assistant::connectHealth) { Text(if (health == 1) stringResource(R.string.health_install_btn) else stringResource(R.string.health_connect_btn)) }
        }
      }
    }
  }
}

@Composable
private fun GlassesPanel(
    s: GlassesManager.State,
    onRegister: () -> Unit,
    onUnregister: () -> Unit,
    onRequestCamera: () -> Unit,
) {
  Panel {
    val (label, color) =
        when {
          s.registration != RegistrationState.REGISTERED -> stringResource(R.string.gl_not_linked) to Palette.Warn
          !s.hasDevice -> stringResource(R.string.gl_off) to Palette.Warn
          s.session == DeviceSessionState.STARTED -> stringResource(R.string.gl_in_use) to Palette.Good
          else -> stringResource(R.string.gl_ready) to Palette.Good
        }
    Row(verticalAlignment = Alignment.CenterVertically) {
      Box(Modifier.size(10.dp).clip(CircleShape).background(color))
      Spacer(Modifier.width(10.dp))
      Column(Modifier.weight(1f)) {
        Text("Ray-Ban Meta", style = MaterialTheme.typography.titleSmall)
        Text(label, style = MaterialTheme.typography.bodySmall, color = Palette.TextDim)
      }
    }
    Spacer(Modifier.height(12.dp))
    when (s.registration) {
      RegistrationState.REGISTERED ->
          Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (s.cameraPermission != true) Button(onClick = onRequestCamera) { Text(stringResource(R.string.gl_allow_camera)) }
            OutlinedButton(onClick = onUnregister) { Text(stringResource(R.string.gl_unlink)) }
          }
      RegistrationState.REGISTERING -> Text(stringResource(R.string.gl_confirm), color = Palette.TextDim)
      else ->
          Button(onClick = onRegister, enabled = s.registration == RegistrationState.AVAILABLE) {
            Text(stringResource(R.string.gl_link))
          }
    }
    if (s.registration == RegistrationState.UNAVAILABLE) {
      Spacer(Modifier.height(8.dp))
      Text(
          stringResource(R.string.gl_need_dev_mode),
          style = MaterialTheme.typography.bodySmall,
          color = Palette.TextDim,
      )
    }
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun VoicePanel(ui: Assistant.UiState) {
  Panel {
    Text(stringResource(R.string.voice_choose), style = MaterialTheme.typography.titleSmall)
    Text(
        stringResource(R.string.voice_choose_sub),
        style = MaterialTheme.typography.bodySmall,
        color = Palette.TextDim,
    )
    Spacer(Modifier.height(12.dp))
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
      NeuralVoice.forCurrentLanguage().forEach { v ->
        val selected = ui.voiceEngine == SecureStore.ENGINE_PIPER && ui.piperVoice == v.id
        val downloaded = runCatching { Assistant.speaker.neural.isDownloaded(v.id) }.getOrDefault(false)
        VoiceOption(
            title = v.label,
            subtitle =
                when {
                  selected && ui.voiceDownload != null -> stringResource(R.string.voice_downloading, ui.voiceDownload)
                  downloaded -> stringResource(R.string.voice_ready, stringResource(v.note))
                  else -> stringResource(R.string.voice_to_download, stringResource(v.note), v.sizeMb)
                },
            selected = selected,
        ) {
          Assistant.setVoice(SecureStore.ENGINE_PIPER, v.id)
        }
      }
      VoiceOption(stringResource(R.string.voice_google), stringResource(R.string.voice_google_sub), ui.voiceEngine == SecureStore.ENGINE_ANDROID) {
        Assistant.setVoice(SecureStore.ENGINE_ANDROID, ui.piperVoice)
      }
      VoiceOption(
          "Cartesia",
          when {
            !ui.hasCartesiaKey -> stringResource(R.string.voice_cartesia_nokey)
            ui.cartesiaVoiceName == null -> stringResource(R.string.voice_pick_below)
            else -> "Online · ${ui.cartesiaVoiceName}"
          },
          ui.voiceEngine == SecureStore.ENGINE_CARTESIA,
      ) {
        if (ui.hasCartesiaKey && ui.cartesiaVoiceName != null) Assistant.setVoice(SecureStore.ENGINE_CARTESIA, ui.piperVoice)
      }
      if (ui.hasElevenKey) {
        VoiceOption("ElevenLabs", stringResource(R.string.voice_eleven_sub), ui.voiceEngine == SecureStore.ENGINE_ELEVEN) {
          Assistant.setVoice(SecureStore.ENGINE_ELEVEN, ui.piperVoice)
        }
      }
    }
    if (ui.voiceEngine == SecureStore.ENGINE_ANDROID) {
      val voices = remember { runCatching { Assistant.speaker.languageVoices() }.getOrDefault(emptyList()) }
      if (voices.isNotEmpty()) {
        Spacer(Modifier.height(12.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
          voices.take(12).forEach { (name, label) ->
            val on = ui.androidVoice == name
            Text(
                label,
                Modifier.clip(RoundedCornerShape(50))
                    .background(if (on) Palette.Clay.copy(alpha = 0.2f) else Palette.Bg)
                    .border(1.dp, if (on) Palette.Clay else Palette.Stroke, RoundedCornerShape(50))
                    .clickable { apply(ui, androidVoice = name) }
                    .padding(horizontal = 12.dp, vertical = 7.dp),
                style = MaterialTheme.typography.labelMedium,
            )
          }
        }
      }
    }
    Spacer(Modifier.height(12.dp))
    Row(verticalAlignment = Alignment.CenterVertically) {
      OutlinedButton(onClick = Assistant::previewVoice) { Text(stringResource(R.string.voice_try)) }
      if (ui.hasElevenKey) {
        Spacer(Modifier.width(8.dp))
        TextButton(onClick = { apply(ui, clearEleven = true) }) { Text(stringResource(R.string.voice_remove_eleven)) }
      }
    }
  }
}

@Composable
private fun CartesiaPanel(ui: Assistant.UiState) {
  var key by remember { mutableStateOf("") }
  var voices by remember { mutableStateOf<List<Triple<String, String, String>>?>(null) }
  var msg by remember { mutableStateOf<String?>(null) }
  var loading by remember { mutableStateOf(false) }
  Panel {
    Text("Cartesia", style = MaterialTheme.typography.titleSmall)
    Text(
        stringResource(R.string.cartesia_sub),
        style = MaterialTheme.typography.bodySmall,
        color = Palette.TextDim,
    )
    Spacer(Modifier.height(10.dp))
    if (!ui.hasCartesiaKey) {
      OutlinedTextField(
          key,
          { key = it },
          Modifier.fillMaxWidth(),
          singleLine = true,
          placeholder = { Text("sk_car_…") },
          visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
      )
      Spacer(Modifier.height(8.dp))
      Button(enabled = key.trim().length > 10, onClick = {
        Assistant.setCartesiaKey(key)
        key = ""
      }) { Text(stringResource(R.string.action_save_key)) }
    } else {
      Row(verticalAlignment = Alignment.CenterVertically) {
        Button(enabled = !loading, onClick = {
          loading = true
          msg = null
          Assistant.loadCartesiaVoices { list, err ->
            loading = false
            voices = list
            msg = err
          }
        }) { Text(if (loading) stringResource(R.string.loading) else if (voices == null) stringResource(R.string.cartesia_show_voices) else stringResource(R.string.action_reload)) }
        Spacer(Modifier.width(8.dp))
        TextButton(onClick = {
          Assistant.setCartesiaKey(null)
          voices = null
        }) { Text(stringResource(R.string.action_remove_key)) }
      }
    }
    msg?.let {
      Spacer(Modifier.height(8.dp))
      Text(it, style = MaterialTheme.typography.bodySmall, color = Palette.Warn)
    }
    voices?.let { list ->
      Spacer(Modifier.height(10.dp))
      Text(stringResource(R.string.cartesia_tap_voice), style = MaterialTheme.typography.bodySmall, color = Palette.TextDim)
      Spacer(Modifier.height(6.dp))
      Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        list.forEach { (id, name, desc) ->
          VoiceOption(name, desc.take(90), ui.voiceEngine == SecureStore.ENGINE_CARTESIA && ui.cartesiaVoiceName == name) {
            Assistant.setCartesiaVoice(id, name)
          }
        }
      }
    }
  }
}

@Composable
private fun VoiceOption(title: String, subtitle: String, selected: Boolean, onClick: () -> Unit) {
  Row(
      Modifier.fillMaxWidth()
          .clip(RoundedCornerShape(16.dp))
          .background(if (selected) Palette.Clay.copy(alpha = 0.12f) else Palette.Bg.copy(alpha = 0.5f))
          .border(1.dp, if (selected) Palette.Clay.copy(alpha = 0.6f) else Palette.Stroke, RoundedCornerShape(16.dp))
          .clickable(onClick = onClick)
          .padding(14.dp),
      verticalAlignment = Alignment.CenterVertically,
  ) {
    Box(
        Modifier.size(18.dp)
            .clip(CircleShape)
            .border(2.dp, if (selected) Palette.Clay else Palette.TextFaint, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
      if (selected) Box(Modifier.size(8.dp).clip(CircleShape).background(Palette.Clay))
    }
    Spacer(Modifier.width(12.dp))
    Column {
      Text(title, style = MaterialTheme.typography.titleSmall)
      Text(subtitle, style = MaterialTheme.typography.bodySmall, color = Palette.TextDim)
    }
  }
}

@Composable
private fun HelpPanel() {
  val context = androidx.compose.ui.platform.LocalContext.current
  Panel {
    Text(stringResource(R.string.help_language), style = MaterialTheme.typography.titleSmall)
    Text(
        stringResource(R.string.help_language_sub, dev.martucc.raybanclaude.Lang.locale.getDisplayLanguage(dev.martucc.raybanclaude.Lang.locale)),
        style = MaterialTheme.typography.bodySmall,
        color = Palette.TextDim,
    )
    Spacer(Modifier.height(8.dp))
    OutlinedButton(onClick = { dev.martucc.raybanclaude.Feedback.openLanguageSettings(context) }) {
      Text(stringResource(R.string.help_change_language))
    }
    Divider()
    Text(stringResource(R.string.help_feedback), style = MaterialTheme.typography.titleSmall)
    Text(stringResource(R.string.help_feedback_sub), style = MaterialTheme.typography.bodySmall, color = Palette.TextDim)
    Spacer(Modifier.height(8.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      OutlinedButton(onClick = { dev.martucc.raybanclaude.Feedback.open(context, dev.martucc.raybanclaude.Feedback.bugUrl()) }) {
        Text(stringResource(R.string.help_report_bug))
      }
      OutlinedButton(onClick = { dev.martucc.raybanclaude.Feedback.open(context, dev.martucc.raybanclaude.Feedback.featureUrl()) }) {
        Text(stringResource(R.string.help_request_feature))
      }
    }
    Divider()
    Text(stringResource(R.string.help_support), style = MaterialTheme.typography.titleSmall)
    Text(stringResource(R.string.help_support_sub), style = MaterialTheme.typography.bodySmall, color = Palette.TextDim)
    Spacer(Modifier.height(8.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      OutlinedButton(onClick = { dev.martucc.raybanclaude.Feedback.open(context, dev.martucc.raybanclaude.Feedback.DONATE) }) {
        Text(stringResource(R.string.help_donate))
      }
      TextButton(onClick = { dev.martucc.raybanclaude.Feedback.open(context, dev.martucc.raybanclaude.Feedback.REPO) }) {
        Text(stringResource(R.string.help_github))
      }
    }
  }
}

<p align="center">
  <img src="docs/cover.png" alt="Claude Glasses: Claude inside your Ray-Ban Meta" width="100%">
</p>

<p align="center">
  <a href="../../releases/latest"><img src="https://img.shields.io/github/v/release/martucc/rayban-claude?label=download&color=D97757" alt="Latest release"></a>
  <a href="../../actions/workflows/build-apk.yml"><img src="https://img.shields.io/github/actions/workflow/status/martucc/rayban-claude/build-apk.yml?branch=main&label=build" alt="Build"></a>
  <img src="https://img.shields.io/badge/Android-12%2B-3DDC84?logo=android&logoColor=white" alt="Android 12+">
  <img src="https://img.shields.io/badge/languages-EN%20%C2%B7%20IT%20%C2%B7%20ES%20%C2%B7%20FR%20%C2%B7%20DE%20%C2%B7%20PT-8FB3E8" alt="Languages">
  <a href="LICENSE"><img src="https://img.shields.io/badge/license-MIT-blue" alt="MIT license"></a>
  <a href="https://www.paypal.me/nicolomartuccio"><img src="https://img.shields.io/badge/donate-PayPal-00457C?logo=paypal&logoColor=white" alt="Donate with PayPal"></a>
</p>

<p align="center">
  <b><a href="#install">Install</a></b> ·
  <b><a href="#what-it-does">Features</a></b> ·
  <b><a href="#screenshots">Screenshots</a></b> ·
  <b><a href="#contributing">Contribute</a></b> ·
  <b><a href="../../issues/new/choose">Report a bug</a></b>
</p>

<p align="center">
  <a href="https://github.com/martucc/rayban-claude/releases/latest/download/ClaudeGlasses.apk"><img src="https://img.shields.io/badge/Download%20APK-Android%2012%2B-D97757?style=for-the-badge&logo=android&logoColor=white" alt="Download APK" height="44"></a>
  <br><sub>Open this page on your phone and tap the button. <a href="#install">Setup takes 2 minutes.</a></sub>
</p>

---

**Claude Glasses** puts Claude inside your Ray-Ban Meta glasses. Say *"Hey Claude"*, talk through
the glasses' microphone and hear the answer in their speakers. Ask about what you're looking at and
Claude takes a photo with the glasses' camera and looks for itself. It can also use your phone:
calls, messages, maps, music, timers, reminders, calendar, weather and news.

Everything runs on your phone and talks straight to [OpenRouter](https://openrouter.ai) with **your own API key**.
No server of ours in between, your memory stays on the device.

> [!NOTE]
> A community side project, **not affiliated with Meta, Anthropic or OpenRouter**. Ray-Ban Meta third-party
> access needs Developer Mode in the Meta AI app.

### Try saying

| 👓 Vision | 📱 Phone | 🧠 Memory |
| --- | --- | --- |
| *"What's in front of me?"* | *"Call mom"* | *"My name is Alex"* |
| *"Translate this menu"* | *"Text Luke I'm 10 minutes late"* | *"Remember I lent the drill to Luke"* |
| *"How many calories is this?"* | *"Take me home"* | *"Where did I park?"* |
| *"Save this receipt"* | *"Timer 10 minutes for the pasta"* | *"Good morning"* (daily briefing) |

**Languages:** English, Italiano, Español, Français, Deutsch, Português. The app follows your
phone's language (or the per-app language in Android settings) and falls back to English; Claude
listens, answers and speaks in that language too.

## Screenshots

<p align="center"><sub>Rendered automatically by CI from the real UI code.</sub></p>

| Talk | Conversation | What I can do | Memory | Settings |
| --- | --- | --- | --- | --- |
| <img src="https://raw.githubusercontent.com/martucc/rayban-claude/ui-shots/dev.martucc.raybanclaude.ui_ScreensSnapshotTest_homeEmpty.png" width="160"> | <img src="https://raw.githubusercontent.com/martucc/rayban-claude/ui-shots/dev.martucc.raybanclaude.ui_ScreensSnapshotTest_homeConversation.png" width="160"> | <img src="https://raw.githubusercontent.com/martucc/rayban-claude/ui-shots/dev.martucc.raybanclaude.ui_ScreensSnapshotTest_guide.png" width="160"> | <img src="https://raw.githubusercontent.com/martucc/rayban-claude/ui-shots/dev.martucc.raybanclaude.ui_ScreensSnapshotTest_memory.png" width="160"> | <img src="https://raw.githubusercontent.com/martucc/rayban-claude/ui-shots/dev.martucc.raybanclaude.ui_ScreensSnapshotTest_settings.png" width="160"> |


## What it does

- **Vision**: "what's in front of me?", "translate this menu", "summarize this page", "what plant
  is this?", "how many calories?", "save this receipt".
- **Hands-free**: "Hey Claude" wake word, offline (Vosk), even with the screen off. Music is
  paused while you talk and resumed after.
- **Phone**: calls (with a 3-second "cancel" window), WhatsApp/SMS with voice confirmation,
  Google Maps navigation, Spotify, timers, alarms, reminders, calendar, flashlight, Do Not Disturb.
- **Messages**: incoming notifications read in the glasses, reply by voice.
- **Your day**: "good morning" briefing with weather, agenda, reminders and news.
- **Live translator**: listens to someone speaking another language and translates in your ear.
- **Notes and memories**: "take a note…", "remember this" (with a photo), "where did I park?".
- **Health** (optional): steps, sleep, heart rate, weight and workouts from Health Connect, read-only.
- **It gets to know you**: Claude starts knowing nothing about you, not even your name. As you
  talk, it learns your name, the people in your life, your tastes and habits, and keeps a short
  diary of your conversations. You can see, edit or wipe all of it in the **Memory** tab. It's
  stored only on your phone. You can also import what another AI assistant knows about you.
- **Voices**: Android TTS, free offline neural voices (Kokoro / Piper via sherpa-onnx), or
  [Cartesia](https://cartesia.ai) with your own key.

## How it works

```
glasses ──BT──▶ mic ─▶ speech recognition (Android, or Meta on-glasses speech)
                              │
                              ▼
                    OpenRouter (Claude) ◀── photo from the glasses
                              │                (Meta Wearables Device Access Toolkit,
                              ▼                 only when needed)
glasses ◀──BT── voice (Android TTS / neural voice on the phone)
```

- **Camera**: [Meta Wearables Device Access Toolkit](https://wearables.developer.meta.com/) 1.1.0.
  The camera stream only starts for the photo and stops right after (battery, privacy LED).
- **Claude**: direct calls from the phone to the OpenRouter chat-completions API
  (`openrouter.ai/api/v1`). Default model `anthropic/claude-opus-5.5`, also Sonnet 5.5 and Haiku 5.5.
  Web search uses OpenRouter's `openrouter:web_search` tool. Model and effort are configurable in Settings.
- **Keys**: encrypted with AES-256-GCM, key held in the Android Keystore; app backups are disabled.
- **All processing on the phone**, never on the glasses.

## Requirements

- Ray-Ban Meta glasses (tested on Gen 2) paired with the **Meta AI** app.
- An Android phone, **Android 12+, 64-bit ARM** (arm64-v8a).
- **Your own OpenRouter API key** from [openrouter.ai/keys](https://openrouter.ai/keys) (starts with
  `sk-or-`). Usage is billed to you by OpenRouter (credits), so set a credit limit on the key.
  Or, if you prefer, a **self-hosted model** (Ollama, LM Studio…): see
  [Use a local model](#use-a-local-model-ollama-lm-studio).
- **Developer Mode** enabled in the Meta AI app (third-party apps can't use the glasses' camera
  without it).

## Install

1. **API key**: create one at [openrouter.ai/keys](https://openrouter.ai/keys) and set a
   credit limit on it.
2. **Meta Developer Mode**: in the Meta AI app go to Settings → App info, tap the version number
   several times until Developer Mode appears, then turn it on.
3. **APK**: on your phone tap
   [**Download APK**](https://github.com/martucc/rayban-claude/releases/latest/download/ClaudeGlasses.apk)
   and open the file (allow your browser to install unknown apps). All versions are in
   [Releases](../../releases).
4. Open **Claude Glasses**, paste your API key, tap **Connect glasses** (Meta AI opens, confirm),
   then **Allow camera**.
5. Tap the orb and talk, or turn on "Hey Claude" in Settings. Say "stop" to end.

Updates install over the previous version and keep your settings and memory.

## Use a local model (Ollama, LM Studio…)

You can swap Claude for any server with an **OpenAI-compatible** chat API: Ollama, LM Studio,
llama.cpp server, vLLM, LocalAI and so on. No OpenRouter key needed.

1. Start the server so the phone can reach it. With Ollama on your PC:
   `OLLAMA_HOST=0.0.0.0 ollama serve`, then `ollama pull gemma4:26b` (Gemma 4 26B A4B: tools
   and vision in one model, a good fit for the glasses) or any model you like.
   On LM Studio turn on "Serve on local network".
2. In the app go to **Settings → Brain → Who answers → Local server** and fill in:
   - **Server address**: the base URL ending in `/v1`, e.g. `http://192.168.1.10:11434/v1`
     (Ollama) or `http://192.168.1.10:1234/v1` (LM Studio).
   - **Model name**: exactly as the server lists it (`ollama list`).
   - **API key**: only if your server wants one (Ollama doesn't).
3. Tap **Save**, then **Test**.

The phone has to reach the server: same Wi-Fi at home, or a VPN such as Tailscale when you're
out. Plain `http://` is allowed for this.

What changes compared to Claude:

| | Claude | Local model |
|---|---|---|
| Chat, memory, personality | ✅ | ✅ (quality depends on the model) |
| Phone actions (timers, messages, calls, weather, news, notes…) | ✅ | ✅ only if the model supports **tool calling** (e.g. Gemma 4, Qwen 3, Llama 3.1+, Mistral). If the server refuses tools, the app falls back to chat only. |
| Seeing through the glasses camera | ✅ | ✅ only with a **vision** model (e.g. `gemma4`, `qwen3-vl`, `gemma3`). Otherwise the app says it can't see. |
| Web search | ✅ | ❌ not available |
| Reasoning effort setting | ✅ | ignored |

Tips: small models (under ~7B) often call tools wrong or answer in the wrong language; 8B to 14B
models with tool support work much better. "Thinking" output (`<think>…</think>`) is stripped
before speaking. The first answer can be slow while the server loads the model in memory.

## Limitations

- "Hey Meta" can't be used by third-party apps, so the wake word is "Hey Claude", detected on
  the phone.
- The Meta toolkit is a developer preview: the app can't be published on the Play Store and is
  for personal use. You need Developer Mode.
- While Claude listens through the glasses' Bluetooth "call" channel, music quality drops; the app
  closes that channel as soon as it can.

## Build it yourself

Android Studio or the command line, JDK 17:

```
./gradlew assembleRelease
```

Without a signing key the build is signed with the debug key. The neural voice needs the
sherpa-onnx native libraries: see the `Download sherpa-onnx native libs` step in
[`.github/workflows/build-apk.yml`](.github/workflows/build-apk.yml).

CI: every pull request is built by `pr-check.yml` without any secrets (debug-signed APK as an
artifact). Every push to `main` is built by `build-apk.yml`, signed with the release key from the
repository secrets, and published as a GitHub Release.

## Feedback

In the app: **Settings → Language and help → Report a problem / Suggest a feature**. It opens a
GitHub issue with your build, phone and language already filled in. You can also
[open an issue](../../issues/new/choose) directly.

## Contributing

Contributions are welcome, from bug reports to code. See [CONTRIBUTING.md](CONTRIBUTING.md).
Good places to start:

- **Translations**: new languages, or better wording in the existing ones (`app/src/main/res/values-xx/strings.xml`).
- **Testing on other phones and glasses** (Oakley Meta, Ray-Ban Meta Gen 1) and reporting what breaks.
- **Wake word**: better accuracy, fewer false triggers.
- **Tap-to-talk** using the glasses' touchpad events (`mwdat-inputs`).

## Support the project

If Claude Glasses is useful to you, a donation helps me keep working on it:

<a href="https://www.paypal.me/nicolomartuccio"><img src="https://img.shields.io/badge/Donate%20with-PayPal-00457C?logo=paypal&logoColor=white&style=for-the-badge" alt="Donate with PayPal"></a>

A ⭐ on the repo helps too. Thank you!

## Disclaimer

Not affiliated with, endorsed by or sponsored by Meta, Anthropic or OpenRouter. Ray-Ban is a trademark of
Luxottica; Meta and Claude are trademarks of their owners. Use at your own risk, especially while
driving: keep your eyes on the road.

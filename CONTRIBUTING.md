# Contributing to Claude Glasses

Thanks for wanting to help! This is a small hobby project, so keep things simple.

## Reporting bugs

Open an issue with:

- phone model and Android version, glasses model;
- app build number (Settings, or the APK name `ClaudeGlasses-N.apk`);
- what you said or did, what you expected, what happened;
- if the app crashed, the crash screen text (the app shows it on the next launch).

Never paste your API keys, and check logs and screenshots for personal data before posting them.

## Pull requests

1. Fork the repo and create a branch from `main`.
2. Keep each PR focused on one thing, and explain in the description what changes for the user
   and how you tested it (on a real phone and glasses if you can).
3. Code style: Kotlin, 2-space indentation, follow the style of the file you're editing.
   Comments in the code are mostly Italian today; English is fine for new code.
4. Don't commit secrets, keystores, API keys or personal data. New features that send data
   anywhere other than OpenRouter must be opt-in and explained in the UI.
5. CI (`PR check`) builds your PR without any secrets. First-time contributors' runs wait for
   maintainer approval. You'll find a debug-signed APK in the run's artifacts.

## Project layout

- `app/src/main/java/dev/martucc/raybanclaude/`
  - `Assistant.kt`: the conversation loop (listen, think, speak) and app state.
  - `ClaudeBrain.kt`: OpenRouter calls and the system prompt.
  - `ChatBrain.kt`: the OpenAI-compatible chat-completions client, shared by OpenRouter and local servers.
  - `tools/Toolbox.kt`: everything Claude can do (camera, calls, timers, weather…).
  - `GlassesManager.kt`: Meta Wearables toolkit (camera, session).
  - `VoiceIO.kt`, `WakeWordDetector.kt`, `NeuralVoice.kt`: audio in and out.
  - `Profile.kt`, `Mind.kt`: what Claude learns about the user, stored on the device.
  - `ui/`: Jetpack Compose screens.
- `tools/sounds/`: script that renders the UI sounds.

## Translations

UI text lives in `app/src/main/res/values/strings.xml` (English, the default) and
`values-it`, `values-es`, `values-fr`, `values-de`, `values-pt`. To add a language:

1. copy `values/strings.xml` to `values-xx/strings.xml` and translate it;
2. add `xx` to `Lang.SUPPORTED` (`Lang.kt`) and to `res/xml/locales_config.xml`;
3. add the spoken stop/yes/no words for that language in `Phrases.kt`;
4. optionally add a neural voice for it in `NeuralVoice.VOICES` (sherpa-onnx Piper models).

Strings ending in `_examples` or `_notes` hold one item per line (`\n`).

## License

By contributing you agree that your contribution is released under the same license as the
project.

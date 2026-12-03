# Pocket AI

A private AI assistant for Android that runs **entirely on your phone**. Its name is **Nova** (you can change it).
No account, no cloud: chats, voice and memory never leave the device. The internet is only used to download models,
play music and when you ask Nova to look something up on the web.

## What it can do

- **Chat with local AI models** (llama.cpp): pick a model or let Auto choose a fast, a "thinking" or an uncensored model for each question. Vision models can read photos.
- **"Hey Nova"**, hands-free, even with the screen locked. Teach it your own voice in 1 minute (Voice → *Teach "Hey Nova" my voice*), so it wakes reliably for your accent.
- **Talks back**: offline speech recognition (English, Gujarati, Hindi) and spoken replies that start while the answer is still being written. Choose from many male/female voices.
- **Music**: "play Kesariya", "pause", "next song" in Metrolist, YouTube Music, YouTube, Spotify or songs on your phone. Music is turned down while Nova listens.
- **Interrupt it any time**: say "Hey Nova" again (or just talk when using earbuds).
- **Web agent**: "browse and find …" — Nova uses a hidden browser; tap *Watch* to see it work in half the screen.
- **Remembers you**: an "About me" memory of lasting facts you mention (only on your phone, editable).
- Alarms, timers, reminders, notes, calls and messages (always asks before sending), opening apps.
- **Light on memory**: about 180 MB while waiting for "Hey Nova"; the AI loads when needed.

## Install

1. Download the latest `PocketAI-x.y.z.apk` from [Releases](../../releases).
2. Open it on your phone and allow installing from this source.
3. Follow [HOW-TO-INSTALL.md](HOW-TO-INSTALL.md) for the first start (downloading a model and the voice files).

Needs Android 8+ and a 64-bit (arm64) phone. 6–8 GB RAM recommended; 1–4B models run well.

## Build from source

The app is built without Gradle (aapt2 → javac → d8 → zipalign → apksigner). See [build-scripts/](build-scripts/):

1. Put the Android build tools, a JDK, `android.jar` (API 34) and the NDK r27c in a build folder (`BUILD_DIR`, default `../pocket-ai-build`).
2. Build the native libraries: `build-scripts/build-native.sh` (llama.cpp) and `build-scripts/build-whisper.sh` (whisper.cpp).
3. Put the prebuilt Vosk, JNA and sherpa-onnx Android libraries in `BUILD_DIR/libs` and `BUILD_DIR/sherpa`.
4. Build and sign the APK with your own key:
   ```bash
   KEYSTORE=/path/to/your.jks KEY_PASS_FILE=/path/to/password.txt ./build-scripts/build-apk.sh
   ```

The version is read from [version.properties](version.properties) and follows [Semantic Versioning](https://semver.org); see [CHANGELOG.md](CHANGELOG.md).

## Built with

| Project | Used for | License |
|---|---|---|
| [llama.cpp](https://github.com/ggml-org/llama.cpp) | running the AI models | MIT |
| [whisper.cpp](https://github.com/ggml-org/whisper.cpp) | speech recognition | MIT |
| [sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx) | wake word, natural voices (Kokoro) | Apache-2.0 |
| [Vosk](https://github.com/alphacep/vosk-api) | live speech recognition | Apache-2.0 |
| [JNA](https://github.com/java-native-access/jna) | Vosk bindings | Apache-2.0 / LGPL-2.1 |

AI models are downloaded from Hugging Face inside the app; each model has its own license.

## License

[MIT](LICENSE)

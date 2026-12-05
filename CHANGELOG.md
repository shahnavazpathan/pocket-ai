# Changelog

All notable changes to Pocket AI. Versions follow [Semantic Versioning](https://semver.org):
**MAJOR**.**MINOR**.**PATCH** — patch = bug fixes, minor = new features, major = big or breaking changes.

## [1.1.0] - 2026-12-05

### Added
- Bluetooth headset microphone: when earbuds or a headset are connected, Nova listens through their mic; it switches back to the phone mic when they disconnect, even in the middle of a session.
- Asks for the Bluetooth permission together with the microphone permission (Android 12+).

## [1.0.0] - 2026-12-03

First public release.

### Features
- Offline chat with local AI models (llama.cpp): model picker, auto switch between fast / thinking / uncensored models, image reading with vision models.
- "Hey Nova" wake word: a general detector plus a personal one trained on your own voice (3 recordings); works with the screen locked.
- Offline speech recognition (Vosk + Whisper; English, Gujarati, Hindi) and spoken replies that start while the answer is still being written.
- Music: plays the right song in Metrolist / YouTube Music / YouTube / Spotify / songs on the phone; pause, next and more. Music is turned down while Nova listens and answers.
- Interrupt Nova by saying "Hey Nova" (or just talking when earbuds are connected); a newer request always replaces an older one.
- Web agent that browses in a hidden browser, with a half-screen "Watch" view.
- "About me" memory that saves only lasting facts about you, on the phone.
- Alarms, timers, reminders, notes, calls and messages (always asks before sending), opening apps.
- Light sleep: frees the AI from memory after 5 minutes idle (~180 MB in background) and reloads on "Hey Nova".
- Stays on: restarts itself after Android stops it, after updates and after a reboot.

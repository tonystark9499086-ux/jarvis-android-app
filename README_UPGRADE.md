# JARVIS – Deep Voice + Hindi/English update

## What changed
- Lowered Android Text-to-Speech pitch (`0.82`) and slightly slowed speech (`0.92`) for a deeper, calmer delivery.
- TTS language now follows the reply script: Hindi voice for Devanagari, Indian English voice for Latin-script replies, with US English fallback if Indian English is unavailable.
- Speech recognition is Hindi-first and requests automatic language detection from compatible Android speech-recognition services. Older recognition engines may continue to behave as Hindi-first.
- The AI instruction now supports Hindi, English, and natural Hinglish instead of forcing Roman Hinglish for every reply.

## Build
1. Extract this ZIP and open the `Jarvis` folder in Android Studio.
2. Create `Jarvis/local.properties` (same folder as the root `build.gradle.kts`) and add:
   `ANTHROPIC_API_KEY=YOUR_API_KEY`
3. Sync Gradle, then Build > Build APK(s).
4. Install the debug APK on your Android phone and grant only the permissions needed for the features you use.

## Voice notes
The exact male voice depends on the Text-to-Speech engine and voices installed on the phone. Pitch/rate tuning makes it deeper, but cannot guarantee a specific actor-like voice. In Android Settings, install/select a high-quality Hindi (India) and English (India) voice if available.

## Important limitations
- This source change has not been compiled or device-tested in this environment.
- Continuous microphone listening requires the visible foreground-service notification and may be restricted by Android battery/privacy controls.
- Android speech-language auto-detection depends on the device's recognition service; it is not guaranteed on every Android version/engine.
- Do not publish an APK containing a private Anthropic API key. A production release should call a secure backend rather than embedding the key in the app.

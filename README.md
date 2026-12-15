# Tiny Reader

A personal Android reader for English text, public HTTPS articles and text-based PDFs. The APK includes Kitten TTS 2 Nano (int8), Otis, a pronunciation dictionary and ONNX Runtime. No account, API keys or first-run model downloads.

## Install and use

Install TinyReader.apk on Android 8 or newer (arm64-v8a or x86_64). Android may ask you to allow the app opening the file to install unknown apps. This is a debug build signed with a local development key.

Paste text or use **Open PDF**. For articles, choose **Fetch link**, paste an HTTPS URL and confirm. You can also paste an HTTPS URL into the editor and tap **Read aloud** to open the confirmation. A successful import replaces the editor contents. Check the extracted text, edit it if needed, then tap **Read aloud**.

Keep the app open while recording. Playback starts when the full recording is ready and the window has focus. Tap **Cancel recording** to discard an unfinished recording. Scroll down to play, pause, seek or delete saved audio.

## Privacy and limits

- Only a confirmed link fetch uses the network, including website redirects. No JavaScript, linked images or tracking scripts are loaded. Android document providers may retrieve remote files themselves. For fully offline use, select a downloaded file.
- Recordings are private mono WAV files (about 2.9 MB per minute). Their filenames include a short excerpt. Android backup is disabled. The list hides and deletes recordings at age 30 days on refresh. A persisted Android job also checks every six hours. Android may defer physical deletion while the app is stopped or the device is asleep.
- Article extraction works best with static HTML under 5 MB. Scans need OCR elsewhere. Complex layouts, passwords and some PDF encodings may prevent extraction. Cleanup uses heuristics for navigation, consent prompts, citations, repeated headers and page numbers.
- Each recording accepts up to 50,000 characters. The lightweight English frontend expands numbers and looks up pronunciations in the model dictionary. It spells unfamiliar words, so proper names can sound different from the full Python frontend. Very long inputs can take substantial time and storage.

## Build from source

Use Linux with JDK 17, Python 3.9+, curl, zip, Android SDK Platform 35 and Build Tools 35.0.0. Set ANDROID_HOME to your SDK directory and put JDK 17 on PATH.

    ./build.sh --test

The first build downloads checksum-pinned dependencies into build/cache. Subsequent builds can run offline. The test option runs cleanup and number checks and generates build/otis.wav on the desktop JVM with the same model and engine as Android. Omit --test for the APK alone. The build compiles Java with javac and D8, packages assets with AAPT2 and signs and verifies build/TinyReader.apk. Preserve build/debug.jks privately if you want to install future local builds over your own build. A different signing key requires uninstalling the old app, which erases its recordings.

## Changing speech models

Implement Speech in src/Speech.java. Supply the sample rate and emit mono signed 16-bit PCM chunks with progress. Change the engine construction in Reader.generate and package any new assets through prepare.py. Wav handles the container, and the activity handles playback and storage. Update the voice label and duration calculation if changing sample rate. The current implementation uses Android Java APIs for file picking, playback and scheduling, with native ONNX inference through its Java interface.

## Device checks

1. Launch in airplane mode. Record a paragraph, pause, seek, resume, then restart the app and replay.
2. Import a local text PDF and check the preview. Cancel a long recording and verify no partial entry appears.
3. Go online and fetch an HTTPS article. Return to airplane mode before generating. Verify the recording still plays and can be deleted.
4. Verify old recordings disappear after 30 days and recent ones remain.

See notices/ for third-party credits and licenses.

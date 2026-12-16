# Tiny Reader

Tiny Reader reads English text, web articles, and PDFs aloud on Android 8+. Kitten TTS 2 Nano runs offline using the Otis voice. Only fetching a link needs internet access.

Recordings stay on your device for 30 days. Tap one to see its transcript, model, and voice.

<p>
  <img src="docs/tiny-reader.png" alt="Tiny Reader editor and saved recording with a Details link" width="45%">
  <img src="docs/recording-details.png" alt="Recording details showing the transcript, Kitten TTS 2 Nano INT8 model, and Otis voice" width="45%">
</p>

## Build

On Linux, install JDK 17, Python 3.9+, curl, zip, Android SDK Platform 35, and Build Tools 35.0.0. Set `ANDROID_HOME` to your SDK directory and run the following command.

```sh
./build.sh
```

The first build downloads the model and dependencies. Install `build/TinyReader.apk` on an arm64 or x86_64 device.

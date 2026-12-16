# Tiny Reader

Tiny Reader reads English text, web articles, and PDFs aloud on Android 8+. Kitten TTS 2 Nano runs offline with Otis and an expanded English pronunciation dictionary. Only fetching a link needs internet access.

You can lock the screen while recording. If Android stops the app, reopen it to resume from the last completed phrase. Temporary audio is removed on completion or cancellation.

Audio is saved as 48 kbps AAC and removed after 30 days. Entries stay until you delete them. Tap **Regenerate** to recreate audio offline from a saved transcript.

<img src="docs/tiny-reader.png" alt="Tiny Reader editor and saved recording with a Details link" width="320">

## Build

On Linux, install JDK 17, Python 3.9+, curl, zip, Android SDK Platform 35, and Build Tools 35.0.0. Set `ANDROID_HOME` to your SDK directory and run the following command.

```sh
./build.sh
```

The first build downloads Nano and its dependencies. To include Mini too, run `./build.sh --with-mini`. Install `build/TinyReader.apk` on an arm64 or x86_64 device.

# Tiny Reader

Tiny Reader reads English text, web articles, and PDFs aloud on Android 8+. Kitten TTS 2 Nano runs on your device using the Otis voice. Only fetching a link needs internet access. Recordings stay on your device for 30 days.

<img src="docs/tiny-reader.png" alt="Tiny Reader with a passage ready to read and a saved recording" width="320">

## Build

On Linux, install JDK 17, Python 3.9+, curl, zip, Android SDK Platform 35, and Build Tools 35.0.0. Set `ANDROID_HOME` to your SDK directory and run the following command.

```sh
./build.sh
```

The first build downloads the model and dependencies. Install `build/TinyReader.apk` on an arm64 or x86_64 device.

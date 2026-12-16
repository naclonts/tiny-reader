# Tiny Reader

Tiny Reader reads English text, web articles, and PDFs aloud on Android 8+. Kitten TTS 2 Nano runs offline with Otis and an expanded English pronunciation dictionary. Only fetching a link needs internet access.

<img src="docs/tiny-reader.png" alt="Tiny Reader playing a sample recording, with 15-second skip controls and the installed version below the recordings list" width="320">

## Recording and playback

Paste text, tap **Fetch link** or choose **Open PDF**, then tap **Read aloud**.
To check which version is installed, scroll to the bottom of **Recordings**.

You can lock the screen while recording. If Android stops the app, reopen it to resume from the last completed phrase. Temporary audio is removed on completion or cancellation.

Playback continues when you switch apps or lock your screen. Use Android’s
media controls to skip 15 seconds or press the headset play/pause button
to pause and resume with the screen locked. The lock screen shows Tiny Reader
without the recording title or transcript.

Brief interruptions such as navigation prompts pause playback until Android
returns audio focus. A manual pause, headphone disconnect or permanent focus
loss cancels automatic resume. After ten minutes paused, the playback service
shuts down. A headset play press can reopen the same recording at its saved
position if Android still routes media buttons to Tiny Reader.

Tap **Play** to show the seek bar. Drag it or tap **−15 s** and **+15 s** to
move while playing or paused. Each recording saves its place on this device
when you switch, pause or leave the app. Tap **Resume** to return to the
displayed time. Finished and regenerated recordings start from the beginning.

Audio is saved as 48 kbps AAC and removed after 30 days. Entries stay until you delete them. Tap **Regenerate** to recreate audio offline from a saved transcript.

## Build

On Linux, install JDK 17, Python 3.9+, curl, zip, Android SDK Platform 35, and Build Tools 35.0.0. Set `ANDROID_HOME` to your SDK directory and run the following command.

```sh
./build.sh
```

The first build downloads Nano and its dependencies. To include Mini too, run `./build.sh --with-mini`. Install `build/TinyReader.apk` on an arm64 or x86_64 device.

After building, run `./test/android/run.sh` with Maven, JDK 17 and unzip
to exercise background playback under Robolectric on Android 14 and 15.
These optional tests download Android framework jars into `build/lifecycle`
and simulate 45 minutes of screen-off playback, activity recreation,
headset and notification controls, interruptions, saved positions and cleanup.

## Pronunciation

Nano and Mini share an offline English pronunciation pipeline. It recognizes
initialisms like US and PDF, looks up words in the Kitten and Misaki dictionaries,
and derives missing possessives, plurals, past tenses and -ing forms from known
words. Remaining words use Flite 2.2's English letter-to-sound rules. These
predictions are approximate, especially for names and non-English text.

Run `./build.sh --test` to check text cleanup, pronunciation, playback,
recording and resume behavior, and synthesize a short sample. Add `--with-mini` to test both
models. To inspect pronunciation coverage locally after the tests, run

```sh
java -cp 'build/test:build/cache/*' app.tinyreader.PronunciationTest transcript.txt
```

Use UTF-8 text, with form feeds between pages to exercise PDF cleanup.
The report prints token counts and lists predicted and spelled words. The
app does not log them.

Regenerate saved recordings to hear the new pronunciations. Reimport a PDF
to apply updated text extraction. A recording interrupted before this update
will restart from its saved transcript because phrase boundaries have changed.

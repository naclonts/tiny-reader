# Tiny Reader

Tiny Reader reads pasted text, web articles, and PDFs aloud on Android 8+.
Choose English or Classical Latin pronunciation with the Otis voice. Both
Kitten TTS 2 Nano and Mini work offline. Fetching an article, checking for
updates and downloading them use the internet.

Tiny Reader follows the device’s light or dark setting. Tap the half-filled
circle beside the title to choose **Parchment** or **Night** instead.

<img src="docs/tiny-reader.png" alt="Listen now in the Parchment queue" width="300"> <img src="docs/night.png" alt="Listening while recording in Night mode" width="300">

## Install on Android

[Download TinyReader.apk](https://github.com/naclonts/tiny-reader/releases/latest/download/TinyReader.apk)
from the [latest GitHub release](https://github.com/naclonts/tiny-reader/releases/latest).
Open it on an arm64 or x86_64 device running Android 8 or later. If Android
asks, allow the browser or file manager to install apps. You can turn that
permission off afterward.

**Moving from a debug build through v0.19** requires a one-time fresh install
if Android reports a signing conflict. Uninstalling permanently deletes the
app’s recordings, transcripts, bookmarks and queue. Save anything you need
before removing an older installation. Android keeps Tiny Reader 2 separate.

### Updating from v0.20 onward

Tiny Reader checks the latest GitHub release when you open the app, at most
once per day. You can disable this or tap **Check for updates** below your
recordings. The request sends no text or recording data.

Tap **Download** when a newer version is offered. The app checks the size,
SHA-256, package, version and signing certificate. Finish unsaved edits and
pause any recording before tapping **Install**. Android may ask you to allow
installs from Tiny Reader. Return to the app and tap **Install** again, then
confirm the update. Android retains your library and queue. You can also
install the latest GitHub APK over the release build. If Android rejects an
update, keep the existing installation and check the signer.

## Recording and playback

Paste text, tap **Fetch link** or choose **Open PDF**. Pick a model and a
pronunciation language, then tap **Add to queue**. The editor clears once
the request is saved, so you can add another recording right away. Each
keeps its own text, source, model and language.
Tiny Reader records one item at a time, starting with the first available item in the queue.

**Fetch link** imports a single HTTPS page, including older documents that
use line breaks between paragraphs. Check the imported character count and
review the text before queuing. Fetch the link again if a previous import
missed part of the page. **Regenerate** uses the transcript already saved.

### Listening while recording

As soon as the first phrase is saved, tap **Listen now** on the queue item.
The button shows how much audio is ready, even before a long book reaches 1%.
You can seek through that audio as the recording grows. If you catch up,
playback waits and continues automatically when more audio arrives.

**Pause audio** lets recording continue. **Pause recording** lets you keep
listening to the saved portion. If you reach the end of that portion, resume
the recording or tap **Retry** if it failed, then tap **Resume audio**.
Listening uses the saved phrases and needs no extra copy of the book.

When recording finishes, the player switches to the finished file and keeps
your place. If you paused playback, it stays paused. For other completed
recordings, tap **Play** or **Resume** in the library. Allow notifications
for background completion alerts. Tapping an alert opens the recording
without playing it.

### Reading rhythm

New recordings use up to 384 model tokens per phrase, up from 180.
Tiny Reader prefers to finish a sentence, then looks for punctuation or
the start of a clause. It avoids leaving short words like “the” and “to”
at the end of a phrase. It trims excess silence at joins and no longer
inserts an ellipsis to force a pause.

Single line wraps and PDF page turns carry no pause of their own. Paragraph
breaks and recognized chapter headings get a longer pause. PDF layout is
inferred from spacing, so check the imported text for unusual layouts.

Queue items created before v0.19 keep their original phrase boundaries so
they can resume safely. Import an older PDF again to use the new layout
handling. **Regenerate** uses the text already stored in the transcript.

### Managing the queue

- Drag the **≡** handle to reorder recordings, or tap it for move options.
  Changing the order leaves the current recording running.
- **Pause** or **Pause recording** keeps an item’s progress and lets the next available one start.
  **Resume** returns the item to its place in the queue. To fit in a short
  article, move it to the top, pause the long recording, then resume the
  long one once the short one starts.
- **Pause all** holds the current and waiting recordings, even across a
  restart. Tap **Resume all** or resume just one. New items can still run.
- **Cancel** discards that item’s progress. The app asks for confirmation
  if the item has saved phrases or needs a retry.

You can lock the screen while recording. After a phone restart, reopen Tiny
Reader. It restores your queue order and leaves manually paused items paused.

### Recovering a recording

Tiny Reader splits text into phrases and saves each one before encoding
it. If a recording fails, the queue moves on. Tap **Why it stopped** on the
**Needs retry** item to check the last failure, model, free space and saved
audio. For example, a storage error shows how much space was free when it
happened. Diagnostics stay on the device and omit the text and source URL.
An abrupt shutdown can leave no error details.

Tap **Retry** on the original item. **Rebuilding saved audio** has its own
percentage as Tiny Reader encodes the saved phrases into a fresh audio file.
**Recording** then shows progress through the text. Only speech after the
last usable checkpoint needs to be generated. With no saved phrases, Retry
starts from the beginning.

In v0.15, **Paused** with **Retry** meant a recording had stopped unexpectedly.
Versions before v0.17 kept no explanation. To reuse their saved phrases,
install an update signed with the same key over the existing app. Keep the
queue item and app data intact. Uninstalling, clearing storage or cancelling
the recording removes those phrases.

### Storage and playback

There’s no character limit on recordings. Long documents take more time,
memory and storage. Allow about 173 MB per hour for saved phrases, including
paused items, plus about 22 MB per hour for the AAC file. For example,
300,000 words at 150 words per minute is about 33 hours of audio and 6.5 GB
at peak. Actual usage varies with speaking speed and pauses. Completion
frees the temporary phrase files and keeps the AAC file.
To check the installed version, scroll to the bottom of **Recordings**.

Playback continues when you switch apps or lock your screen. Use Android’s
media controls to skip 15 seconds or press the headset play/pause button
to pause and resume with the screen locked. The lock screen shows Tiny Reader
without the recording title or transcript.

Brief interruptions such as navigation prompts pause playback until Android
returns audio focus. A manual pause, headphone disconnect or permanent focus
loss cancels automatic resume. After ten minutes paused, the playback service
shuts down. For a finished recording, a headset play press can reopen it at
its saved position if Android still routes media buttons to Tiny Reader.
For an unfinished recording, use **Resume audio** in the queue.

Tap **Play** or **Listen now** to show the seek bar. The waveform scrolls past a central
playhead using the audio in the recording. It stops when paused, scrolled
out of view or in the background. No microphone permission is needed.

Drag the seek bar or tap **−15 s** and **+15 s** to
move while playing or paused. Each recording saves its place on this device
when you switch, pause or leave the app. Tap **Resume** to return to the
displayed time. Finished and regenerated recordings start from the beginning.

Audio is saved as 48 kbps AAC and removed after 30 days. Entries stay until you delete them. Tap **Regenerate** to recreate audio offline from a saved transcript.

## Build

On Linux, install JDK 17, Python 3.9+, curl, zip, Android SDK Platform 35, and Build Tools 35.0.0. Set `ANDROID_HOME` to your SDK directory and run the following command.

```sh
./build.sh
```

The first build downloads both models and their dependencies. The local debug
APK is written to `build/TinyReader.apk`. Keep this build separate from your
release device. Its debug key cannot update a release build.

### Publishing a release

Keep the original encrypted `tiny-reader.p12` and its password backed up
separately outside the repository. Never regenerate the signing key. The
public certificate SHA-256 is
`7c271769beee54274eac3193c15a1f535e5891d3328ed37bdcc96d7eb03b75a7`.

1. Once, set the repository Actions secrets `TINY_READER_KEYSTORE` (base64
   of the encrypted PKCS12 file) and `TINY_READER_PASSWORD`. On a trusted
   computer with GitHub CLI authenticated as the owner, JDK 17 and OpenSSL,
   run `release/configure.sh /path/to/private-directory`. This directory
   must contain `tiny-reader.p12` and `password.txt`. Keep both private.
2. Increment both `versionCode` and `versionName` in AndroidManifest.xml.
   Merge the reviewed changes into main. Run **Build Android APK** manually
   to test signing without publishing from a branch.
3. Tag the reviewed commit with the exact version, e.g. `git tag v0.21`,
   then `git push origin v0.21`. The tag workflow builds, tests, verifies the
   pinned signer, and publishes `TinyReader.apk` and `update.json` together.
   Only tag trusted commits. Never reuse version codes or replace assets in
   a published release.

For a manual release, run `release/local.sh v0.21 /path/to/private-directory`
using the matching version. Outputs are under `build/release/`. If the
workflow is unavailable, publish these two files on the matching GitHub tag
with `RELEASE_TAG=v0.21 release/publish.sh`. A missing or mismatched key stops
signing. No debug key is substituted.

### Optional download page

Run `./build.sh --test` to build the signed APK and voice samples, then run
`python3 download/build.py`. Serve only `build/download/` over HTTPS or on
localhost so the browser can use Web Crypto. Keep access private for
private builds. The page checks each 2 MiB part against its SHA-256 digest
and assembles the original signed APK in order on the device. The full
file digest is listed under **Installing on Android**.

With Python Playwright and Chromium installed, run `python3 test/download.py`
to simulate a truncated part, a corrupt part and a connection failure.
The test reloads the page and compares the saved APK with the signed build.

### Android tests

After building, run `./test/android/run.sh` with Maven, JDK 17 and unzip
to exercise the queue, notifications and background playback under Robolectric on Android 14 and 15.
These optional tests download Android framework jars into `build/lifecycle`
and simulate 45 minutes of screen-off playback, activity recreation,
headset and notification controls, interruptions, saved positions and cleanup.
They also check playback while recording, catching up to the latest phrase,
and switching to the finished file.

## Pronunciation

### English

Tiny Reader uses nearby words and punctuation to pick between pronunciations.
Try “I live near a theater that plays live music” or “They record the record.”
It also softens “to” in connected speech and uses a fuller vowel before a
pause. “And” uses the vowel in “hand” without forcing emphasis.
These rules can still guess wrong when the sentence is ambiguous.

Nano and Mini share an offline English pronunciation pipeline. It recognizes
initialisms like US and PDF, looks up words in the Kitten and Misaki dictionaries,
and derives missing possessives, plurals, past tenses and -ing forms from known
words. Remaining words use Flite 2.2's English letter-to-sound rules. These
predictions are approximate, especially for names and non-English text.

### Classical Latin

Choose **Classical Latin** before queuing a passage. The selection applies to
the entire recording. For a book alternating between English and Latin, queue
the passages separately. The app remembers the last selection.

Try “Vēnī, vīdī, vīcī.” Latin mode uses hard *c* and *g*, pronounces consonantal
*v* like English *w*, and reads *ae* like the vowel in “eye.” A small offline
dictionary supplies vowel lengths for common words, including forms found in
medieval religious texts. Spelling and syllable rules cover unfamiliar words.
Macrons can distinguish words such as *venī* and *vēnī*. An acute accent can
mark stress. Otis is trained on English, so vowel length and rolled *r* are
approximate.

### Checking pronunciation

Run `./build.sh --test` to check text cleanup, pronunciation, playback,
recording and resume behavior, and synthesize a short sample with both
models. To inspect pronunciation coverage locally after the tests, run

```sh
java -cp 'build/test:build/cache/*' app.tinyreader.PronunciationTest transcript.txt
```

Use UTF-8 text, with form feeds between pages to exercise PDF cleanup.
The report prints token counts and lists predicted and spelled words. The
app does not log them.

Existing audio stays unchanged. Jobs queued before v0.18 finish with their
original English rules to preserve saved phrase boundaries. To hear the new
rules, queue the text again or regenerate a recording after its audio expires.
Regeneration reuses the saved language and assumes English for older entries.

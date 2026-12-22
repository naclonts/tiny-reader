# Android release and recovery

Only the original v0.20 private key can update those installations. Keep
`app.tinyreader`, min SDK 26 and this public certificate SHA-256 unchanged.

    7c271769beee54274eac3193c15a1f535e5891d3328ed37bdcc96d7eb03b75a7

## Recover and protect the key

1. On a trusted Linux machine with JDK 17, recover the owner's original
   December 19 signing backup from private storage. Check access privately.
   The public APK, fingerprint and GitHub secrets cannot restore a lost key.
   If recovery fails, stop releases. Never generate a replacement or change
   the pin to make a build pass. Keep existing installations and recordings.
2. In a private encrypted directory outside the checkout (mode 700), restore
   `tiny-reader.p12` and a single-line `password.txt` (mode 600). Disable
   tracing and screen sharing. Run `release/configure.sh /private/path --check`
   from a reviewed checkout. This works offline, checks alias tinyreader,
   matches the DER certificate and signs a temporary certificate request.
   For an independent comparison, run `apksigner verify --verbose --print-certs TinyReader.apk`
   on the [original release](https://github.com/naclonts/tiny-reader/releases/tag/v0.20).
3. Keep two independently encrypted offline copies at separate locations,
   with the password and recovery instructions separately in a password
   manager. Test restoration from each copy now and periodically. Remove
   temporary plaintext copies by disposing of the encrypted workspace.
   Never paste keys, passwords or base64 into logs, tickets or chat.
4. Before enabling automation, protect main with required review, restrict
   creation of v* tags to maintainers, block tag updates/deletion and enable
   immutable releases. Create the GitHub environment `android-signing` with
   deployment rules for branch main and tags v* only. Require an independent
   reviewer where available. Review the exact commit and workflow before
   each approval (preflight and sign). Older tags retain their old workflows.
5. Authenticate the owner with GitHub CLI. Only when ready to overwrite
   both environment secrets, run `release/configure.sh /private/path --apply`.
   This writes TINY_READER_KEYSTORE (base64 PKCS12) and TINY_READER_PASSWORD
   via stdin. Writes are separate. If interrupted, reapply both before use.
   Check names with `gh secret list --env android-signing -R naclonts/tiny-reader`.
   Remove any same-named repository or inherited organization secrets to
   prevent fallback outside the protected environment. Never rely on Actions
   for backup.

## Prepare a release

- Leave failed v0.21 untouched. Use a new version such as 0.22 with code 22.
  Increase versionName and versionCode in AndroidManifest.xml beyond all
  distributed builds, including private previews. Never reuse a tag or code.
- On Linux with ANDROID_HOME, platform 35 and Build Tools 35.0.0, run
  `python3 -m unittest discover -s release`, `./build.sh --test --unsigned`
  and `release/rehearse.sh`. Rehearsal rejects a disposable key against the
  production pin (expected warning), then signs and verifies in a temporary
  copy with its own test pin. No test artifacts survive. PR and main CI have
  no signing credentials.
- Merge after review. In Actions run **Build Android APK** on main. Confirm
  preflight and signing pass and publish is skipped. Download TinyReader,
  unpack under build/release and run
  `PATH="$ANDROID_HOME/build-tools/35.0.0:$PATH" python3 release/check.py verify v0.22 build/release`
  from that commit. Substitute the actual version throughout.
  A local alternative is `release/local.sh v0.22 /private/path` from a
  clean reviewed checkout. Both routes require the public latest update.json.
- On a disposable device with v0.20, create sample recordings, transcripts
  and a queue. Save edits, pause recording, install with
  `adb install -r build/release/TinyReader.apk`, reopen and verify playback,
  transcripts and queue. Stop on any conflict. Never uninstall or clear data.
- Only after those checks, push a fresh matching vX.Y tag on that reviewed
  main commit. A tag push can publish. The serialized workflow validates
  the tag, latest code, signer and both uploaded draft digests before making
  the release public. Verify the latest download links and **Check for updates**
  from a second v0.20 test installation.

## Interrupted releases

Inspect the Actions run, remote tag and GitHub releases including drafts
before retrying. If already public, verify both downloads and stop. Never
replace public assets. Fix errors in a higher version. For an incomplete
unpublished draft, have the owner inspect and discard only that draft,
keeping the tag. Retry failed jobs within seven days or rerun all jobs on
the unchanged trusted commit after fixing infrastructure. A code fix needs
a new version and tag. A failed latest lookup or missing digest blocks
publication. Never bypass those checks or rerun the old v0.21 workflow.

[GitHub secure use](https://docs.github.com/en/actions/reference/security/secure-use)
and [Android signing](https://developer.android.com/studio/publish/app-signing).

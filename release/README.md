# Android release and recovery

Only the original v0.20 private key can update those installations. Keep
`app.tinyreader`, min SDK 26 and this public certificate SHA-256 unchanged.

    7c271769beee54274eac3193c15a1f535e5891d3328ed37bdcc96d7eb03b75a7

## One-time owner setup on Debian

Start on your own encrypted laptop with an encrypted external drive mounted.
Check the protections in step 4 below first. Disconnect screen sharing.
Install prerequisites if needed with
`sudo apt install gh python3 default-jdk-headless`. Use a current official
GitHub CLI and a private terminal. Run as your normal user from this reviewed checkout.

    python3 -I release/bootstrap.py

1. Sign in through GitHub CLI as naclonts if prompted. The script checks owner
   admin access, environment reviewer and branch/tag rules, signing secret
   names and access to the environment encryption public key. GitHub checks
   actual write permission on upload. No token belongs in chat.
2. Enter the absolute path of a private directory on the second drive.
   Create one with `mkdir -m 700 /path/on/mounted-drive/tiny-reader` first.
   The script requires a different filesystem. You must verify the drive is
   persistent and encrypted. Do not use a RAM disk or temporary storage.
3. Enter the original v0.20 PKCS12 path if available. Only if permanently
   lost and a one-time incompatible reset has been authorized, type `RESET`.
   Save a unique random password in your password manager first (at least
   20 printable ASCII characters without spaces for a new key). Type it
   twice at the hidden prompts. No password file is created.
4. The script keeps one identity in `~/.tiny-reader-signing/tiny-reader.p12`,
   copies the encrypted PKCS12 to your backup directory, compares the bytes
   and proves the private key works from each copy. Type `UPLOAD` after
   saving the password separately. The script sends both values via stdin
   to GitHub CLI for android-signing only. It verifies names and records
   public fingerprint and upload timestamps locally. Eject and secure the
   drive. Keep the laptop directory, including receipts, intact.
5. Send **only the public SHA-256 certificate fingerprint** for review.
   No pin, tag or release is changed. A reset cannot update v0.20. Wait
   for a reviewed pin migration and the continuity tests below.

For a retry use exactly the same command, drive and password. Existing
receipted uploads are skipped. If GitHub accepted a write before its local
receipt was saved, or files or timestamps disagree, stop for private owner
inspection. Never delete the identity to fix an upload. For a lost laptop
restore the backed-up key against the then-current reviewed pin using the
offline procedure below. The bootstrap recovery prompt targets v0.20 only.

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
4. **Before adding signing credentials**, remove repository-level and inherited
   organization-level TINY_READER_KEYSTORE, TINY_READER_PASSWORD and
   APPROVED_APK_SHA256 secrets. Otherwise GitHub can fall back to those
   values. A selected ref can change its own workflow before any in-repo
   trust check executes. Restrict main writes to trusted maintainers, restrict
   creation of v* tags to maintainers, block tag updates/deletion and enable
   immutable releases. Create the GitHub environment `android-signing` with
   deployment rules for branch main and tags v* only. Require trusted reviewers and disable bypass.
   A sole maintainer who triggers and reviews deployments must leave
   Prevent self-review off. Review the exact commit SHA, including direct
   main pushes, before each approval.
   Create a separate android-promotion environment for v* tags only with
   required owner review. Keep signing keys out of it. Do not enable automated
   releases if these protections cannot be configured. Review the exact commit and workflow before
   each approval (preflight and sign). Older tags retain their old workflows.
5. Authenticate the owner with GitHub CLI. Only when ready to overwrite
   both environment secrets, run `release/configure.sh /private/path --apply`.
   This writes TINY_READER_KEYSTORE (base64 PKCS12) and TINY_READER_PASSWORD
   via stdin. Writes are separate. If interrupted, reapply both before use.
   Check names with `gh secret list --env android-signing -R naclonts/tiny-reader`.
   Never rely on Actions for backup.

## Prove signing continuity before relying on automation

After restoring the original key, run Build Android APK manually twice on
main in separate workflow runs. Verify each signed artifact independently
as below and compare the SHA-256 certificate digest from apksigner with
the published v0.20 pin. Record the run IDs, commit, package, version code,
certificate and APK hashes. The APK hashes can differ. The certificate must
stay the same. Test the upgrade from the public v0.20 APK to the exact tag
build before approving publication.

If the key cannot be recovered, stop. A new identity cannot update v0.20.
Any separately approved reset requires owner-controlled encrypted backups,
successful independent restores, protected environment access and a reviewed
pin change. Before distributing a reset build, use two separate clean CI runs
on increasing versions with the same stored key. On a fresh test device,
install the first, save sample data and update in place to the second.
Keep the old public assets and document the compatibility break.

## Prepare a release

- Leave failed v0.21 untouched. Use a new version such as 0.22 with code 22.
  Increase versionName and versionCode in AndroidManifest.xml beyond all
  distributed builds, including private previews. Never reuse a tag or code.
  Preflight checks both numeric coordinates against v0.21, Latest and every
  public release including prereleases. It blocks missing update.json files.
  Deleted releases and private previews require an owner-maintained record.
  The first candidate after the reserved tag is v0.22 (code 22).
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
  main commit. The tag run builds again. Manual run approval does not carry
  over. Leave the android-promotion job waiting for review.
- Download the **tag run's** TinyReader artifact. Compare the unzipped APK's
  sha256sum to the sign job summary, verify both files with the command above,
  and repeat the v0.20 device test on a fresh test installation with that
  exact APK. Reject approval on any mismatch or lost data.
- After the device test passes, put only that APK's lowercase SHA-256 into
  the android-promotion environment secret APPROVED_APK_SHA256, then approve
  the waiting deployment. Environment secrets load when the job starts.
  The job compares the downloaded bytes to this value before draft creation,
  checks both uploaded digests, publishes and compares Latest downloads and
  the updater's tag-specific APK byte for byte. Clear the approval value
  afterwards. A rebuild with a different digest needs another device test.
  Verify **Check for updates** from a second v0.20 test installation.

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

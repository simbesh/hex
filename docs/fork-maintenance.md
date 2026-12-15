# Maintaining simbesh/hex

Start each refresh from a clean branch at `origin/dev`. Keep the anomalyco
merge in the branch history. Commit fork adaptations separately by feature so
they can be reviewed or replayed independently. Open the PR against
`simbesh/hex:dev` and retain both parents when merging it.

## Before merging

```sh
git fetch origin dev
scripts/check-remote-upstream.py --fetch --base origin/dev
```

The check uses Git's merge machinery on committed trees. It lists files that
need conflict resolution and counts PNG conflicts separately. Add `--strict`
to return 1 on conflicts. A clean merge can still break API calls, behavior
or layouts. Review the files below even when Git can combine them.

Compare Carl's new patches and the first-parent diffs of his merges. His
branch is rebased periodically. Prefer fixes already in anomalyco, and take
only relevant, reviewed changes from Carl. Use `git cherry-pick -x` for a
self-contained fix. Record the original SHA and rationale for adaptations
and deferrals in [the inspection record](remote-upstream.json). Advance
each revision only through the work actually integrated or inspected.

## Fork changes and where they connect

Android paths below are relative to `android/app/src/main/java/ly/anoma/hex/`
unless specified. Keep shared code responsible for invoking the fork feature.
Keep the feature's implementation, tests and resources together where possible.

| Feature | Fork implementation | Shared files and behavior to check |
| --- | --- | --- |
| Pairing and authentication | `src/remote.rs`, `src/remote/pairing.rs`, `src/control/cli/remote.rs` | Check the CLI, listener startup and Labs gates. Preserve existing pairings, private endpoints, revocation, descriptive labels and separate platform fields. |
| Desktop transcription | `src/local_api/remote.rs` and its submodules | Check HTTP routing, transcription service, streaming and dictation cleanup. Finish delivering the response before usage, logging and journaling. Settings reads and failures leave last use unchanged. |
| Device management | `src/rune_ui/remote_devices.rs`, `src/desktop/i18n/remote_devices.rs`, `src/rune_ui/tests/remote_devices.rs` | Check Labs registry, settings, platform capabilities, overlays and scenes. Verify QR pairing, removal confirmation and read-only settings on Android. |
| Phone transcription | `remote/Remote*.kt`, Android remote resources | Check `MainActivity`, `HexSettings`, `speech/MicCapture` and `SpeechOptions`. Home, keyboard and Quick Settings can use the paired computer. Other apps' speech requests stay local. Preserve optional fallback and avoid processing the server's text twice. |
| Clipboard sync | `remote/RemoteClipboard.kt`, `src/local_api/remote/clipboard.rs`, Linux paste adapter | Both ends opt in independently. Check the keyboard listener, authenticated settings, Wayland copy and notification. Keep sync independent of history and dictation. |
| Keyboard options | `typing/ForkTypingPreferences.kt`, `keyboard/PushToTalkDelay.kt`, `res/values*/strings_fork_keyboard.xml` | Preserve stored keys and the typing listener. Check `TypingPreferences`, `HexSettings`, `HexKeyboard` and `KeyboardView`. Logo hold uses 100, 150, 200, 250 or 350 ms (default), independently of the normal key delay. |
| Clipboard history and suggestions | `keyboard/StripClipboard.kt`, `Clipboard*.kt`, `JustCopied.kt` | Check `StripView`, keyboard tools and field changes. Retain previews and Paste beside suggestions. Password fields allow explicit paste without a preview. |
| Optional English typing engine | `typing/Gboard*.kt`, `TypingBackend.kt`, `TypingEngineRows.kt` and JNI declarations | Check tap and swipe decoding, predictions, corrections and personalization. Keep Hex as default. Follow [the import and privacy rules](android-gboard.md). |
| Desktop attribution and updates | `src/rune_ui/sidebar/fork_footer.rs`, `src/linux/fork_update.rs`, `src/rune_ui/tests/fork_footer.rs` | Check sidebar layout and release notes, i18n, Linux host and actions. Only the slug in **fork: simbesh/hex** links to the repository. A local version click can request the installed user update service once. |
| Android updates | `android/app/src/fork/`, `.github/workflows/android-fork-release.yml` | Check Gradle identity, manifest, Home and keyboard notices, password suppression and browser hand-off. Preserve the package, signing certificate, fork-only links and workflow run-number offset. |

Persistent clipboard history keeps 20, 50 or 100 recent unpinned entries and
up to 20 pins. Check pinning, unpinning, clearing and pasting older entries
after a restart. Optional images have a 10 MiB per-image and 64 MiB history
budget. Keep sensitive clips and Hex's own copies out of history.

## After merging

1. Compare the fork with the actual merge parent using `git diff --stat <sha>`.
   Update [the inspection record](remote-upstream.json) and rerun
   `scripts/check-remote-upstream.py --strict` on committed changes.
2. Run `scripts/check rune_ui remote local_api labs control::settings i18n`.
   Regenerate changed scenes with `HEX_UPDATE_GOLDENS=1`, inspect both themes
   and recheck without that variable. Keep upstream images for unaffected
   scenes. Run the Labs generator and site tests when the catalog changes.
3. Run `cargo build --locked --bin hex` and
   `cargo clippy --locked --bin hex -- -D warnings` with `HEX_LOCAL_BUILD=1`
   for the installed Linux fork. Test the version action at minimum size.
4. Run `android/gradlew -p android --no-daemon :app:testDebugUnitTest :app:assembleDebug`.
   Use an isolated server and timestamped test device for [live validation](android-remote-validation.md).
   Pair, check settings, transcribe fixture audio with fallback off, then revoke.
5. After merging to dev, check the fork workflow, release checksums, package,
   version, ABI and signing certificate. Install the signed release over the
   existing app and verify the installed code. Follow [Android release and update details](android-remote.md).

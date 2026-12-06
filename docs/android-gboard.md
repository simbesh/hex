# Gboard typing engine experiment

Labs → Keyboard → Typing engine selects **Hex** (default) or **Gboard (English)**.
One selection controls tap suggestions, automatic space corrections, next-word
predictions using preceding context, and swipe decoding. Dictation is independent.
Other languages retain their existing Hex engines. Existing feature controls such
as Autocorrect and Swipe typing still decide whether those features are enabled.

Choose Import Gboard APK, then import the installed Gboard or select an APK file.
The supported version is **18.6.10.1002251336, ARM64**. The import remains on this
device, outside backups. No Gboard APK, native library, dictionary, converted word
list, or decompiled implementation is included in the repository or Hex APK.
An unsupported version is rejected without replacing an existing import.

## Integration

The importer extracts the full original English dictionary and native decoder,
verifies both exact SHA-256 hashes, and installs immutable files. This is not a
unigram/bigram conversion: the native decoder consumes the original model format.
The Java declarations under `com.google.android.keyboard.client.delight5` describe
the JNI registration ABI only. `GboardWire` implements the small protobuf subset
needed to communicate with that pinned version.

`TypingBackend` connects one provider to `TypingWord` and `SwipeReader`. Gboard
receives measured key centres, raw taps or gesture points, and up to 1,024 preceding
characters. Tap events use Unicode codepoints, not Android keycodes. Automatic
correction comes from the native space-commit response, never from blindly picking
the first suggestion. A swipe's best reading comes from its composing-text edit;
the candidate list contains alternatives. Explicitly restored words and personal
shortcuts preserve Hex's existing behavior.

The native library runs in a private, non-exported `:gboard` service process.
Requests are serialized; the client queue and wait are bounded. Each query resets
the native decoder and reloads the pinned model before replaying its complete
token or gesture. Ending a native session or aborting composition alone does not
clear retained gesture history; reusing it caused preview fragments to accumulate. Deselecting the
engine cancels gestures and pending suggestions, closes its client, and discards
its decoder. The service exits its dedicated process when unbound. A missing,
damaged, slow or crashed decoder leaves literal typing available and reports that
Gboard is unavailable; it does not silently substitute Hex predictions.

With Gboard selected, completed typed words and confirmed suggestion/swipe choices
update Gboard's native dynamic user-history model. It stores word frequencies and
up to two preceding words in `noBackupFilesDir/gboard-learning`, then reloads this
model alongside the bundled model after each synthetic query reset. Native
prediction queries and previews never learn; Hex sends explicit committed-word
updates through Gboard's `DynamicLm` API. This is the pinned decoder's native
personal model, not a copy of the installed Gboard app's private history or its
entire application learning pipeline.

Learned words affect tap completions, swipes and next-word predictions; repeated
use strengthens them. Android personal-dictionary words (including Hex's explicit
learned words) are also synchronized into a native personal-dictionary model for
swipes, while Hex retains its existing shortcut behavior. At most 10,000 personal
entries are synchronized. History is pruned periodically with a 90-day cutoff;
new learning pauses if the history file exceeds 8 MiB, preserving existing data.

Passwords, email/URL/terminal fields, unsupported-language stand-ins and editors
requesting no personalized learning never generate history updates. Dictation,
paste and mere previews do not teach this model. Native tracing and crash files
remain disabled; general native persistence stays at `/dev/null`. No network
requests or text logs are introduced.

**Labs → Keyboard → Clear Gboard learning** clears native word/context history;
it preserves Android's personal dictionary and the imported model. A generation
counter rejects learning queued before the clear. Turning the typing engine back
to Hex stops Gboard learning without deleting its saved history.

**Settings → Keyboard → Suggest swear words** also controls Gboard's
native `block_offensive_words` preference (runtime protobuf field 4, inverted).
It applies to tap suggestions and swipe decoding; turning it off restores both
native and Hex filtering. It permits predictions rather than forcing a word to
rank first: the synthetic `shit` swipe succeeds, while `fuck` may still rank as
`duck`. This does not import Gboard's learned history, account personalization,
UI, or subsequently downloaded language packs.

## Pinned inputs

| Input | SHA-256 |
| --- | --- |
| `lib/arm64-v8a/libintegrated_shared_object.so` | `fd45696e791c9bca92945a9ad6d3af82b6b690c30913549b5324343660af6302` |
| Decompressed `res/iZX.dict` (`raw/main_en_us_d3`) | `840cb55e692e142e704299a4cc8f51ea70673e1e7d0c187baa32389fa985df97` |

The model is 9,264,824 bytes decompressed; the decoder is 33,995,120 bytes.
The XZ importer bounds input size, expanded size and decompression memory. The
hash pins are also the compatibility boundary: changing them requires rerunning
the native fixtures, checking the protocol, and validating the new version.

## Validation

Validated on 2026-12-06:

- `:app:testDebugUnitTest :app:assembleDebug`: 502 tests initially; 536 tests after stacking on the upstream refresh; 540 tests with persistent learning, zero failures.
- `NativeCheck.java`, using the built Hex APK on a physical ARM64 phone: original
  APK import, native `tge` → `the` correction, a synthetic `hello` swipe, and
  100 repeated context queries. The swipe regression sends eight growing previews
  before the final gesture; it reproduced accumulated gibberish before the reset
  and produces `hello` afterwards. This run took approximately 2.3 seconds.
- Context fixtures distinguish `thank you so ` → `much` from `it is so ` → `nice`,
  and `I am going to ` → `be` from `would you like to ` → `go`. These use the same
  last word with different earlier context.
- `IpcCheck.java`, in a separate temporary test package on the physical phone:
  installed-Gboard import, native loading inside Android's application sandbox,
  private service binding, prediction over Binder, and eight swipe gestures
  with previews at 1× and 3× coordinate scales and uptime-based timestamps.
  Swear-word regression checks toggle `shi` → `shit` suggestions off/on/off and
  verify `shit` swipes are allowed only when enabled, at both coordinate scales.
  Persistent-learning checks teach `zorvex` after `hello`, verify native prefix
  completion, next-word ranking and swiping, then reopen the service and verify
  those results again. A personal-dictionary `xelvix` swipe also succeeds. Clearing
  history removes the learned next-word prediction. JVM engine tests exercise
  actual typed-word commits, confirmed swipe alternatives, and private-field gates.
  These passed through the private service on the physical phone; one initial
  tap query returned empty under the client's bounded wait, then rerun passed.
  Client/service shutdown and reopening passed on rerun; one immediate reopen
  exceeded the fixture's five-second readiness window.
  The temporary test application was then uninstalled.
- Merge validation preserves upstream model sharing, locale-independent casing,
  apostrophe handling, and rejected-correction guards.
- JVM tests cover provider routing across taps/prediction/swipe, full context,
  explicit-word protection, personal shortcuts, unsupported-language/address
  gates, malformed protobuf and preservation of existing imports on failure.

The installed Hex app was not replaced. The debug APK identity and signature were checked; its default build number was
not changed for distribution. Interactive typing, settings screenshots,
and release signing/publication have not been validated by these checks.

### Repeating the service check

Build Hex debug normally. Set `JAVA_HOME` and `ANDROID_HOME`, then run
`android/scripts/gboard/build-check.py --stdlib <Kotlin-stdlib.jar> --output <temporary-directory>`.
Sign `test-unsigned.apk` with a local test key using `apksigner`, install it on an
ARM64 test device with the supported Gboard installed, and run:

```sh
adb shell am instrument -w ly.anoma.hex.gboardprobe/ly.anoma.hex.typing.IpcCheck
adb uninstall ly.anoma.hex.gboardprobe
```

The test package has no activities, keyboard registration, network permission,
or microphone permission. It neither enables an IME nor accesses another app's
private data. `NativeCheck.java` is an additional `app_process` fixture; compile
it against Hex's debug Kotlin classes, dex it, and place that JAR plus the built
Hex APK on the classpath. Its arguments are a temporary import directory and,
optionally, a supported Gboard APK path. Fixtures contain only synthetic text.

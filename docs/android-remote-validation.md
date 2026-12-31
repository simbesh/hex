# Remote transcription validation

Validated on 2026-12-01 with an Android 16 / API 36 x86_64 emulator and a
Linux desktop using a Vulkan speech model. The phone APK targets ARM64,
Android 12 or newer, application ID `ly.anoma.hex.remote`.

- Android: all 463 JVM tests passed, including eight remote-client cases for
  protocol compatibility, server formatting, fallback, cancellation, invalid
  pairing, redirects, private HTTP addresses, and QR parsing.
- Desktop: 37 Hex remote tests and five router remote tests passed (one router
  test remained ignored); 85 Labs tests, persisted-settings CLI coverage,
  and Labs translation coverage passed.
- `cargo clippy --locked --bin hex -- -D warnings` passed. The check script's
  formatting, source-size, and Nix pin checks passed.
- Labs metadata was regenerated; all 62 site tests passed after installing
  dependencies and generating development release data.
- Desktop UI golden rendering completed in light and dark. Updated Labs
  snapshots were visually inspected; unrelated regenerated snapshots were
  discarded because they are outside this change.
- Emulator paired through the actual Android screen, storing its token with
  Android Keystore. Local fallback was disabled. An 11-second bundled speech
  fixture was injected into the emulator microphone without playing audio.
  The Android keyboard sent the recording to the desktop and inserted the
  expected transcript. The server logged GPU inference and completion.
- With the test server stopped, another recording displayed the unreachable
  computer error and inserted no additional text. Unauthenticated uploads
  were rejected with HTTP 401.
- The ARM64 APK's Android signature, application identity and ABI were checked.

The downloadable APK is a debug-signed development build, not a Play Store
release. Physical-phone microphone, battery, and camera QR scanning still
need verification on the target phone. Existing network/VPN configuration is
used unchanged; this fork installs or starts no VPN.

## Desktop pairing and Android settings follow-up

- All 893 desktop UI tests passed (four ignored), including pairing dialog,
  Labs gating, device removal confirmation and fork-label checks. Updated
  sidebar goldens and new light/dark pairing scenes accompany the change.
- All 464 Android JVM tests passed. The settings request tests cover bearer
  authentication, read-only GET, malformed data, revoked access and older
  servers without the endpoint.
- The final remote-focused run passed 41 Hex and five router cases (one
  router case ignored). Clippy and code-shape checks passed.
- Live HTTP checks verified unauthorized access is rejected, paired clients
  receive only the service summary, POST is unsupported, and revocation
  immediately rejects the same token.
- The Android emulator paired through the app and displayed the loaded
  desktop model, compute device and processing settings. The desktop QR
  screenshot decoded successfully. Light/dark pairing screens and the
  Android read-only settings card were visually inspected.
- Version 0.2.4 is an ARM64 debug APK using the existing signing key; its
  signature, version, package ID and minimum Android version were checked.

## Device identity and deferred last-used tracking

- 468 Android JVM tests passed, including configured-name preference,
  manufacturer/model fallback, timestamped emulator names and the separate
  platform field in pairing requests.
- 45 Hex remote tests and five router tests passed (one router case ignored);
  all 33 translation tests passed. Desktop clippy and source-shape checks passed.
- Live tests held the pairing-store lock while receiving progress dictation,
  plain dictation and timed transcription responses. Each full response
  completed before the lock was released; last-used persistence followed the
  release. Settings reads and invalid audio did not advance last-used time.
- Socket tests verify that transcript bytes and EOF precede blocked
  bookkeeping. Store tests cover legacy records, monotonic timestamps and
  revocation racing with a delayed usage update.
- The Android emulator paired through its real form and persisted an
  Android-emulated UTC timestamp name and a separate Android platform. Updated
  desktop device detail goldens were inspected in light and dark themes.
- Response-path audit moved completion logs after delivery, avoided journal-only
  copies when journaling is disabled, and replaced migration/runtime-applying
  settings loads with read-only reads during transcription processing.

## Fork in-app updater

- All 476 Android JVM tests passed, including release/build ordering, draft and
  unrelated release filtering, origin checks, duplicate assets, checksum/size
  rejection, cancellation and package/version/certificate compatibility.
- The emulator discovered the real fork release, downloaded and verified it,
  cancelled and retried a download, opened Android’s unknown-source permission
  screen, and reached Android’s update confirmation through a private content
  URI. Android installed the published APK successfully; the saved remote
  pairing preferences were byte-for-byte unchanged. The updater never runs
  on keyboard-show or transcription paths.
- Full Android lint reports 53 existing errors in unchanged files (remote
  translations and pre-existing Android API usages). The fork updater adds no
  lint errors; its strings cover all existing Android locales.

- Repeated-install testing exposed Android reusing an earlier installer result
  for an identical content URI. Cached APK filenames now include the build
  number. A second install opened a fresh confirmation and updated the emulator
  to the published build 11 while preserving its pairing preferences. All 476
  JVM tests passed again after the fix.

## Browser updates and keyboard notice (build 13)

- Debug ARM64 assembly and all 474 JVM tests pass. Release parsing tests cover
  persisted selections, rejection of non-fork URLs, and hiding an installed build.
- An emulator build with test versionCode 11 detected the published fork build 12.
  Download update opened Chrome with the exact build 12 GitHub APK URL.
- Visually checked the keyboard's update notice in Android Settings search.
  Tapping the notice opened Hex Remote's main activity. Password fields clear
  the notice and skip checks, using the upstream Preview implementation.
- Removed REQUEST_INSTALL_PACKAGES, the update FileProvider and private APK
  download/install code. Browser/Android now own download and installation.
- Release workflow passes actionlint. Prior installer testing above documents
  builds 11–12; build 13 deliberately replaces that flow.

## Upstream refresh (2026-12-02)

- Integrated anomalyco/dev through `6e237bea` (46 commits). Carl's head remains
  `9a633a35`; patch-equivalence inspection found no new remote changes to port.
- Preserved the fork's paired-device router alongside upstream's blocking
  connection setup and dedicated threads for long-lived local API streams.
  Fixed the imported worker-pool test fixture to emit its level sample after
  audio attachment: starting a second dictation prunes an earlier queued sample.
  The fix changes test setup only.
- Desktop build and `cargo clippy --locked --bin hex -- -D warnings` passed.
  The targeted `scripts/check` run passed 1,110 Hex tests (four ignored) and
  five router tests (one ignored), covering remote/local API, Labs, settings,
  translations and Rune UI. Formatting, source-shape and Nix-pin checks passed.
  An initial snapshot run selected an unavailable software Vulkan driver;
  rerunning with the available GPU resolved the rendering failures.
  Another 59 dictation processor, English casing and Bluetooth-policy tests
  passed (two ignored). All 12 golden/render checks passed again with the
  canonical test build label; affected light/dark images were inspected,
  including remote pairing, device details and the fork footer.
- Android ARM64 debug assembly and all 496 JVM tests passed. The APK retains
  `ly.anoma.hex.remote`, Hex Remote, Android base version `0.2.3`, and the
  expected signing certificate. Local validation used build 8; publication
  continues to assign a new increasing build through the existing workflow.
- All 63 site tests and 88 TypeScript SDK tests passed, together with SDK type
  checking, build and package dry-run. The unchanged fork release workflow
  passes actionlint.
- Live isolated-server tests verified authenticated read-only settings, rejected
  unauthenticated and revoked tokens, and completed progress, plain dictation
  and timed transcription responses while the pairing metadata lock was held.
  Last-used timestamps were saved after response completion; settings reads and
  invalid audio did not change them.
- An Android 16/API 36 x86_64 emulator installed the merged app, paired through
  the real pairing form with a timestamped device name and separate Android
  platform, displayed the loaded model and computer settings, and transcribed
  injected fixture audio with local fallback disabled. The app displayed the
  expected text and remote-computer attribution. No live microphone or audible
  playback was used. The test pairing was revoked and the emulator's previous
  remote preferences restored. This was not a physical-phone test.

## Upstream refresh (2026-12-06)

- Merged anomalyco/dev through `18afcb20` (113 commits) on a maintenance
  branch from the fork's `origin/dev`. Desktop base is 3.6.1; Android retains
  upstream base 0.2.3 / code 6 and the existing fork build-number scheme.
- Inspected Carl's `8deb95aa`: its only new patch bypasses local reprocessing
  for iOS paired-server transcripts. Android already does this. No server or
  protocol changes were imported; the iOS-only patch is recorded as deferred.
- Resolved clipboard conflicts by retaining configurable persistent history,
  paste recency and explicit password-field Paste while adopting upstream's
  asynchronous persistence and keyboard fixes. Kept remote routing alongside
  upstream's accept-loop changes and moved the Remote devices modal variant
  into upstream's extracted overlays module. Fixed an imported Clippy warning
  in meeting status and gated a macOS-only test import appropriately.
- Linux native build and `cargo clippy --locked --bin hex -- -D warnings`
  passed. Formatting, code-shape and Nix-pin checks passed.
- The targeted desktop suite ran 1,242 tests: 1,240 passed initially. The
  snapshot-isolation check initially encountered PulseAudio creating its
  cookie in the temporary home; it passed with an explicit external test
  cookie (alongside eight meeting-status tests). The platform-golden sweep
  exceeded the default 60-second limit and passed alone under the repository's
  CI timeout. Updated light/dark snapshots were visually inspected, including
  remote pairing and the fork footer. All 12 golden/isolation checks then
  passed again without updating snapshots, using that CI profile and cookie.
- Android ARM64 debug assembly and all 528 JVM tests passed. An x86_64 emulator
  build also assembled. Verified package `ly.anoma.hex.remote`, label Hex
  Remote, ARM64 ABI, and a certificate matching the previously published APK.
  These local builds used the default code 8 for testing, not distribution.
- Live isolated-server checks passed for authenticated read-only settings,
  unauthenticated/revoked rejection, and progress/plain/timed transcription.
  All three responses completed while the pairing metadata lock was held;
  last-used persistence followed delivery. Settings reads and invalid audio
  did not advance last use.
- An Android 16/API 36 x86_64 emulator paired through the actual form using a
  descriptive timestamped name and separate platform, displayed the desktop
  model/settings, and delivered fixture audio to the desktop with fallback
  disabled. Server completion and last-used tracking confirmed delivery. This
  was not a physical-phone or keyboard text-insertion check. The test pairing
  was revoked and previous emulator pairing preferences restored. Audio used
  injection with an isolated null audio device, without audible playback.
- All 63 site tests and 88 SDK tests passed, plus SDK type checking, build and
  package dry-run. The unchanged fork release workflow passed actionlint.
- Per Simon's instruction, this refresh is committed locally only: no push,
  PR, installed desktop replacement, or APK publication.


## Clipboard sync (2026-12-09)

- Added opt-in Android clipboard sending and a separate desktop Labs receiver,
  using the existing pairing token and network policy. Tested independently
  of remote transcription and on-device clipboard history.
- Android ARM64 and x86_64 debug builds and 546 JVM tests passed, including
  authenticated UTF-8 delivery, rejected payloads, failure handling and bounded
  latest-copy delivery. Pairing a computer resets clipboard consent.
- Desktop validation passed strict Clippy, 139 focused tests including settings,
  Labs, localization, platform parity and goldens, plus the clipboard handler
  tests after the native notification adapter change. The 63 site tests passed.
- An Android 16 emulator paired through the real settings form. After opening
  and hiding Hex's keyboard, copying multiline Unicode text in a separate test
  app replaced the Wayland desktop clipboard byte-for-byte. Remote transcription
  was off and clipboard history was not enabled. Disabling clipboard sync
  prevented the next copy from changing the desktop clipboard.
- Verified the native D-Bus notification request and successful receipt after
  copying. Its title/body contain no clipboard text. The implementation uses
  D-Bus directly, avoiding a dependency on the external libnotify helper.
- Inspected Android's new setting and desktop light/dark snapshots. Refreshed
  the Linux Labs golden and added focused clipboard-control goldens. Emulator
  preferences were restored and its temporary fixture app removed. Physical
  phone background/idle behaviour was not exercised in this validation.

## Upstream refresh (2026-12-16)

- Integrated anomalyco through `7aed8730` (desktop 3.8.1, Android 0.2.3,
  code 6). Reviewed Carl's five first-parent commits through `d835df52`.
  [The inspection record](remote-upstream.json) explains each decision.
  No new Carl patch or pairing migration was needed.
- Verified the [maintenance check](fork-maintenance.md) against the previous
  fork tip and the integrated branch. It reported 19 non-snapshot conflicts
  and 126 snapshot conflicts before integration and zero afterward. Both
  disposable Git history tests passed.
- The local Linux binary built and passed strict Clippy. Reviewed 220 new or
  changed desktop snapshots across light and dark themes. Verified that the
  fork credit fits between the version row and OpenCode credit, including a
  minimum-size window with a translated meeting restart delay.
- Both Android ARM64 and x86_64 debug builds and 627 JVM tests passed. Checked
  application ID, version, ABI and the development signing certificate. The
  110 site tests and actionlint on the unchanged release workflow passed.
- An isolated desktop server accepted a timestamped pairing, served read-only
  settings and rejected unauthenticated and revoked requests. Plain, timed
  and streaming fixture responses completed while the device metadata lock
  was held. Last use advanced only after delivery and lock release.
- An Android 16 emulator paired through the settings form, showed the desktop
  model and transcribed a 22-word fixture on the desktop with fallback off.
  Audio was injected through an isolated audio device. Temporary pairings
  were revoked. This did not exercise a physical phone microphone.
- The broad desktop run covered 1,348 UI, remote, local API, Labs, settings
  and localization tests. Five initially failed. After correcting the
  sidebar layout, scrolling to the language picker, checking both credits
  and sending short HTTP test requests in one write, all 94 targeted checks
  passed. The malformed-request test also passed 20 consecutive runs.
- One known failure remains in `the_first_run_moves_cleanly`. The reduced
  motion handoff reported two flashes of the message bubble in frames 44–55.
  A separate build of the upstream desktop code at `7aed8730` reproduced both
  findings at the same coordinates. Neither the animation nor its test
  thresholds were changed here.

## Keyboard image previews (2026-12-20)

- All 634 Android debug unit tests passed and the ARM64 debug APK built.
- On an Android 16 emulator, decoded synthetic PNG, JPEG and WebP images
  at 501×6001, 6001×501, 200×200, 30×60 and 240×239. Each had a green
  square at the top left with a blue upper-left quarter and red outside.
  With a 100 px limit, the strip returned a 100×100 square (30×30 for
  the small image). All four quadrant samples matched the expected colors.
  History thumbnails retained the far red end of both long images.

## Centered keyboard previews (2026-12-20)

- All 634 Android debug unit tests passed and the ARM64 debug APK built.
- Repeated the five image sizes above in PNG, JPEG and WebP with the
  green square centered. Both region decoding and the full-frame fallback
  produced square previews with the expected colors in all four quadrants.
  History previews retained the ends of the long images.
- On an Android 16 emulator, the keyboard showed the center of a 400×4000
  image in light mode and a 4000×400 image in dark mode. Tapping each
  preview delivered the original dimensions to the receiving editor.

## Clipboard history grid (2026-12-20)

- All 637 Android debug unit tests passed. The new tests cover mixed clips,
  pinned order, empty history and narrow, phone and tablet widths. The ARM64
  debug APK built and its signing certificate matched the fork certificate.
- On an Android 16 emulator at 384 dp wide, the keyboard displayed three
  full rows of four images. Checked light and dark themes, mixed rows,
  clipped text, scrolling and alignment of an incomplete final row.
- With synthetic clips, verified text paste and full-size image paste,
  Pin, Unpin, Delete, Cancel and Clear with pinned items. Holding a tile
  in the bottom row brought its actions into view.

## Upstream refresh (2026-12-21)

- Integrated 59 anomalyco commits through `e8393fe6` (desktop 3.9.1,
  Android 0.2.4, base code 7). Carl's head stayed at `d835df52`. The
  [maintenance check](fork-maintenance.md) found no new remote patches.
  Both disposable Git history tests passed.
- Kept the remote device strings in the new translation table and included
  both clipboard reception and recording options in platform parity checks.
  Fixed two imported test fixtures for ambiguous meeting prefixes and
  recording metadata. No pairing or protocol migration was necessary.
- Linux build and strict Clippy passed. Reviewed 195 changed or new UI
  snapshots across light and dark themes, including remote device details,
  the fork footer and the new recording editor. All 110 site tests passed.
- All 641 Android debug unit tests passed. ARM64 and x86_64 APKs built.
  Verified the ARM64 package, label, ABI and certificate against the previous
  release. The fork release workflow passed actionlint.
- An isolated service rejected unauthenticated and revoked tokens and
  returned read-only settings to paired clients. Progress, plain and timed
  fixture responses finished while the metadata lock was held. Last use
  advanced after unlocking and stayed unchanged on settings reads and errors.
- Paired a read-only Android 16 emulator through the real pairing form with a
  timestamped name and Android platform. It showed the loaded model and
  3.9.1 server, then transcribed injected fixture audio with local fallback
  disabled. Verified the transcript and attribution on the home screen and
  the last-used timestamp on the server. Revoked test pairings and stopped
  the emulator. No physical microphone or audible playback was used.
- All 1,682 selected desktop tests passed, covering Rune UI, remote and
  local APIs, Labs, settings, translations, meetings, dictation processing
  and screen recording. The previously failing onboarding motion check
  passed with upstream's updated allowance. A separate 99-test run passed
  for Linux dictation and paste, listener wake-up, vocabulary, transcription
  service and local OCR.

## Upstream refresh (2026-12-26)

- Integrated 94 anomalyco commits through `bac78fb1` (desktop 3.9.1,
  Android 0.2.4, base code 7). Carl's head remained at `d835df52`.
  Both maintenance history tests passed. The desktop Remote dictation
  lab is opt-in and separate from paired Android transcription. Pairings
  and the remote protocol are unchanged.
- Linux build and strict Clippy passed. Reviewed 224 new or changed
  snapshots in light and dark themes, including paired devices, the fork
  footer and capture UI. The site passed 117 tests. The SDK passed type
  checking, 97 tests, build and a package dry run.
- All 666 Android debug unit tests passed. Built ARM64 and x86_64 APKs.
  Verified the ARM64 package, label, ABI and signing certificate against
  fork build 39. The fork release workflow passed actionlint.
- An isolated desktop rejected unauthenticated and revoked requests.
  Authenticated settings were read-only. Progress, plain and timed
  responses delivered transcripts while the metadata lock was held.
  Last use advanced after unlocking and stayed unchanged on settings
  reads and failed audio.
- Paired a read-only Android 16 emulator with a timestamped name and
  Android platform. Verified the loaded desktop model and version, then
  transcribed the prerecorded speech fixture with local fallback off.
  Checked the transcript, desktop attribution and last use. Revoked the
  test pairing and stopped the emulator. All audio used virtual devices.
- Exercised the Android settings filter and clipboard keys with synthetic
  text. The fork keyboard showed a single compact clipboard preview with
  its tools enabled. Copy and paste worked from the strip.
- A separate run passed 177 tests covering Linux input and dictation,
  spoken formatting, audio formats and transcription.
- All 160 control tests passed. The broader desktop run passed 2,052 of
  2,054 tests. Updated two stale assertions for unified History search
  and the renamed HUD controls. All 33 History tests passed on rerun,
  followed by all four focused HUD and History checks, including both
  original failures.

## Upstream refresh (2027-01-01)

- Merged 92 commits through anomalyco `256f9a2f` into the fork from
  `ba90fc18`. Carl's `d835df52` had no new patches or merge changes.
  Desktop remains 3.9.1 and Android remains 0.2.4 (base code 7).
- All 703 Android JVM tests passed. Built ARM64 and x86_64 debug APKs.
  Verified the ARM64 package, label, ABI and certificate against published
  build 40. The compiled updater selected build 40 from the live fork feed
  for an older client and hid it for a current client. The fork publication
  workflow passed actionlint.
- Ran the compiled Android client on the JVM against an isolated Linux
  service. A timestamped Android client paired, read authenticated service
  details, sent the 11-second fixture with fallback disabled and received
  processed text with desktop attribution. Revocation blocked the next
  request without invoking local inference. Removed the test pairings.
  No phone or emulator installation, live microphone or audio playback.
- The service rejected anonymous and revoked requests and had no settings
  mutation route. Progress, plain and timed transcripts arrived with the
  pairing metadata lock held. Last use advanced after release and stayed
  unchanged for settings reads and invalid audio.
- Inspected both themes of the updated settings, shortcuts, Labs, release
  notes and screenshot editor, plus device management and the fork footer.
  Verified the update action at 860 × 560. Pairing codes decoded in both
  themes at that size and at the larger fixture size.
- All 134 site tests and 100 SDK tests passed, along with SDK type checking,
  build and package dry run. The navigation test accepts Bun's root link
  while retaining the checks for the active page and Vite links.
- The Linux local build and Clippy with warnings denied passed. All 2,080
  selected desktop tests passed with GPU rendering required. Three processes
  could not launch during a concurrent relink and passed on retry and again
  in a separate run. All ten focused device and footer checks passed with
  the new minimum-size fixtures. No desktop installation or physical
  keyboard, screenshot paste or end-to-end phone clipboard test was performed.

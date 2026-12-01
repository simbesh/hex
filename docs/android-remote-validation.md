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

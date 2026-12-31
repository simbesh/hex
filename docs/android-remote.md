# Android remote transcription (unofficial fork)

This fork follows `anomalyco/hex` and imports Carl Assmann's paired-device
server protocol. Android's pairing and fallback flow follows his iOS client;
it uses Android's existing settings, recording and keyboard insertion code.

## Connect a phone

On Android, open **Labs → Transcribe with a computer**, or use the same action
during setup. Turn on **Remote transcription**, then scan the server's pairing
QR or enter its address and one-time code. A scan fills the form; **Pair
computer** confirms the connection. The token is encrypted with Android
Keystore and excluded from backups. **Forget computer** removes it locally;
`hex remote revoke <device-id>` invalidates it on the server.

The pairing form defaults to the Android device's configured name, falling
back to manufacturer/model, and lets you edit it before pairing. Emulator
pairings default to `Android-emulated-<UTC timestamp>`. The request includes
an optional `platform` field (`android`, `ios`, `windows`, `linux`, `macos`)
separately from its friendly `label`; older clients remain compatible.
The desktop shows name, device type, paired time and last-used time. Old
pairings without metadata show an unknown type and “Not recorded”. Last used
means a successfully delivered transcription, not opening settings or a failed
request. The server sends the full response and EOF before persisting that
timestamp, so a file lock or slow disk cannot hold up the client's result.

The existing `carlassmann/hex` server works with its normal QR format and HTTPS
address. This Android client uses `POST /pair` and
`POST /remote/dictations?progress=1`, with a per-device bearer token. The server
applies its model, language, vocabulary and Modes. Android inserts the final
text without applying a second round of formatting. A server Mode can target
the application name **Android**.

**Fall back to this device** controls whether a failed remote request runs
local inference. It is on initially; turn it off for a strict remote client.
The local model is not loaded when remote transcription succeeds. Pairing
during setup skips the optional 190 MB model download; the APK still bundles
the small fallback model. Recording and text stay in memory on the phone.

## Run this fork's desktop server

Enable **Labs → Remote devices**, then open **Manage devices…**. Enter the
computer address and private listen IP, choose **Pair device**, and scan the
QR on your phone. Use **Restart Hex** after enabling or changing the listener.
Keep the pairing window open until the phone connects. Paired devices appear
in this window with their pairing date; **Remove…** revokes their access after
confirmation. The sidebar shows **fork: simbesh/hex**
below the version, with the repository slug linking to its source.

**Labs → Remote dictation** selects a provider for desktop dictation and
Annotate. Leave it off if you only want to pair your phone. Paired uploads
use the computer’s local speech model through **Remote devices**.

You can also pair from the CLI.

```sh
hex settings set labs.remote_devices true
# Example only: replace both addresses with your server's actual private IP.
hex remote pair --listen 192.168.1.20 --address http://192.168.1.20:47831
hex restart
```

`--listen` accepts a specific loopback, LAN or private VPN interface, never a
wildcard or public IP. It is saved in the private pairing store. The default
is loopback. `HEX_REMOTE_PORT` overrides port 47831. Restart after enabling the
service or changing its listener. A headless machine can run `hex service`.
The server must already have a speech model installed and selected.

For HTTPS through a reverse proxy you manage, leave the listener on loopback
and provide the proxy's address to `--address`. Standard TLS certificate
validation applies. Nothing installs, starts or requires Tailscale or another
VPN: Hex uses the network you already have.

Plain HTTP needs **Allow HTTP on a private network** on Android. It carries
audio and the token without application-level encryption; use a trusted LAN
or your existing encrypted VPN. The client checks literal IPs and every DNS
answer against its private-address policy, uses no HTTP proxy, and refuses
redirects. Public addresses require HTTPS. No self-signed-certificate bypass
is provided.

## View computer settings

A connected phone shows the server version, fork, speech model, loaded state,
compute device, language, selected Mode, AI cleanup state and transformation
count. **Refresh settings** fetches the current values. These settings are
view-only; change them on the computer. Older servers without this endpoint
can still transcribe. Only paired devices can read this summary, and it never
includes credentials, prompts or vocabulary contents.

## Adjust push-to-talk on the keyboard

Open **Labs → Keyboard → Push-to-talk delay** and choose 100, 150, 200, 250 or
350 ms (the default). Hold the Hex logo until recording starts, then release
to finish. A shorter tap starts hands-free dictation. Tap ✓ to finish.

The delay applies only to the logo. **Hold delay** still controls accents,
symbols and the spacebar. The SwiftKey layout’s comma keeps its 350 ms delay.

## Clipboard keys

**Labs → Keyboard → Clipboard keys** adds Copy, Paste and, when history is
enabled, Clipboard beside the Hex key. Copy uses the selection or the whole
field if nothing is selected. The row stays hidden in password fields and
when Keyboard tools or the existing Paste preview occupies the strip.
Explicit Paste in password fields remains available through Keyboard tools.

With **Keyboard tools** and **Offer what I just copied** enabled, turn on
**Offer links, emails and codes** for an extra button beside the full text
when there is room. Hex looks for the relevant part on the phone. Tapping
that button inserts just the part. The full Paste preview stays available
beside typing suggestions.

## Quick paste a screenshot

In **Labs → Keyboard**, turn on **Save screenshots to clipboard** and grant
read access to the local **Screenshots** folder. The picker starts in
**DCIM/Screenshots** on Samsung and **Pictures/Screenshots** elsewhere.
If your phone saves screenshots elsewhere, select that folder instead.

Take a screenshot. The Hex keyboard shows a square cropped from the center
of the image. Tap the thumbnail to paste the full image
in an app that accepts images. Hold it to hide it. A newer copy takes priority.

Hex checks for new PNG, JPEG and WebP files with names starting
with `Screenshot` in the selected folder when Android reports media changes
and when the keyboard opens. It skips files from before setup or more than
five minutes old, and hides previews in password fields.

This lab works without **Keyboard tools** or **Clipboard history**. Screenshots
go on the Android system clipboard and can be pasted by other apps. Hex
only retains images in its history if both **Clipboard history** and
**Paste copied images** are enabled. Desktop clipboard sync only sends text.
Turning the lab off stops watching and releases the folder permission.
It leaves the original files in place.

## Browse clipboard history

With **Clipboard history** enabled, open **Clipboard** from the keyboard.
The grid adapts to the keyboard width. On a typical phone, a row fits four
images, two text clips, or a mix of both. Images show a center crop and
text previews show up to three lines. Tap a tile to paste the full item.

Hold a tile to pin, unpin or delete it. Pinned clips appear first with a
pin icon. **Clear** asks for confirmation and keeps pinned clips.

With **Delete all copied texts** enabled in Keyboard Labs, **Delete all**
appears below the tiles when a text is pinned. Confirming removes all
saved text, including pins. It leaves saved images and their pins intact.

## Sync the phone clipboard to the desktop

On a Wayland Linux desktop, enable **Labs → Remote devices** and **Labs →
Receive clipboard**. On the paired phone, open **Labs → Transcribe with a
computer** and enable **Sync clipboard to computer**. Both clipboard switches
start off. Remote transcription itself can remain off once the phone is paired.

While Hex is the phone's selected default keyboard and its keyboard service is
alive, newly copied plain text is sent even with the keyboard hidden. Clipboard
history is independent and need not be enabled. Receiving a clip replaces the
desktop clipboard without typing or pasting into the focused application, then
shows a Hex notification without the copied text. Linux needs `wl-copy` and a desktop notification service on the session D-Bus;
other desktop adapters are not implemented yet.

Sensitive-marked clips, Hex's own copies, password/no-learning fields, blank
text, URI-only clips and text over 10,000 UTF-16 units are skipped. Sync stores
no clips, sends no existing clipboard when enabled, and never replays an offline
backlog. At most one upload and the latest pending copy are held in memory.
Turning sync off or forgetting the computer cancels pending work. Switching
away from Hex as the default keyboard removes Android's background access;
Android stopping its service also stops observation until it starts again.

The authenticated endpoint is `POST /remote/clipboard` with
`Content-Type: text/plain; charset=utf-8` and at most 40,000 bytes. It uses the
existing paired-device bearer token and the same HTTPS/private-HTTP policy as
transcription. Success is `{copied: true, notified: boolean}`; notification
failure does not undo a successful copy. `/remote/settings` reports
`clipboardSupported` and `clipboardEnabled`. Text never enters Hex event logs
or transcription history. Older desktop builds reject the new endpoint without
affecting transcription.

## Build Android

Use JDK 21 and an Android SDK with platform 36, NDK 27.2.12479018 and CMake
3.22.1. Set `JAVA_HOME` and `ANDROID_HOME` for your machine.

```sh
cd android
./gradlew --no-daemon :app:assembleDebug :app:testDebugUnitTest
# x86_64 Android emulator:
./gradlew --no-daemon -PhexAbi=x86_64 :app:assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

## Fork versions and automated releases

The default Android version fields track the imported upstream Android version
(currently `0.2.4`, at the base in `docs/remote-upstream.json`). Remote debug
APKs append `+simbesh.<build>` to that version. `hexForkBuild` supplies both the
suffix and Android's increasing version code; local builds default to 8.
Build 8 is for local testing only. Published upgrades must use a code above
every previously shipped build, even when the upstream version changes.

The **Android fork release** workflow publishes an ARM64 development APK and
`SHA256SUMS` to this fork's GitHub Releases after Android-related changes merge
into `dev`. It can also be run manually on `dev`. Releases are marked as
prereleases, with tags such as `android-v<version>+simbesh.<build>`. The workflow's run
number plus 7 supplies the build number; retain the workflow identity and this
offset so codes stay increasing. Failed runs may leave gaps. Reruns never
overwrite a published release; use a new manual run for another build.

Build and JVM-test jobs have no signing secrets. A separate publish job
checks the artifact hashes, signs with `HEX_REMOTE_KEYSTORE_BASE64`, verifies
the expected certificate (`HEX_REMOTE_CERTIFICATE_SHA256` repository variable),
and uploads the APK and its checksum. That key is the same development key as
existing Hex Remote installations. Keep its private backup; changing it breaks
in-place upgrades. No source checkout or Gradle code runs in the signing job.

The default ABI is ARM64 for phones. These development APKs use application
ID `ly.anoma.hex.remote` and the name **Hex Remote**, so they coexist with
official Hex and Hex Preview. They are signed with the builder's debug key,
include a fork-specific updater and are not Play Store releases. Preserve that key
to update the same installation. Production signing is a separate step.

## Current scope

- Completed recordings, with progress heartbeats while the server works.
- The existing Android one-minute recording limit remains.
- No live partial text or vocabulary sync in this first Android version.
- Five-second connection timeout, fifteen-second inactivity timeout and a
  two-minute overall request deadline. Cancellation discards the result and
  does not trigger local fallback. Completed uploads are never retried
  automatically.
- Remote output obeys the computer's settings. Phone formatting and language
  settings apply to local mode and fallback only.

## Keep the fork current

See [the fork maintenance guide](fork-maintenance.md) for the change register,
merge conflict check and validation steps.

`docs/remote-upstream.json` records the upstream base, Carl's inspected head
and the imported server commit. The cherry-pick preserves his authorship and
source SHA. We own subsequent Android, networking and compatibility changes.

```sh
scripts/check-remote-upstream.py --fetch
```

The report fetches upstream and Carl independently, shows upstream commits
not yet integrated, and compares changes to Carl's remote-protocol files by
patch equivalence. It does not merge, cherry-pick or overwrite anything.
Carl rebases `carl/dev`, so a changed SHA alone is not a new fix. Inspect the
patch before importing it. Integrate upstream on a branch, resolve conflicts,
then run the Android suite and the desktop checks for `remote`, `labs` and
settings. Repeat a phone-to-desktop transcription before publishing an APK.
If upstream ships a different protocol, migrate deliberately rather than
silently changing existing pairings.

## In-app updates

From fork build 13, Hex Remote follows upstream Preview's browser update flow.
It checks `simbesh/hex` releases when the app opens and at most once a day from
non-password keyboard fields. Checks run on a background worker, outside the
transcription path. Automatic checks can be disabled; **Check now** remains
available. Development prereleases are included and ordered by Android build
code. Desktop and upstream APKs are never selected.

An available update appears on the home screen and in a dismissible keyboard
notice. Tapping the notice opens Hex Remote; **Download update** opens the
validated fork APK URL in the browser. The browser downloads it; open the file
and confirm **Update** in Android's installer. The browser may require permission
to install unknown apps. Hex Remote itself requests no install permission and
no longer downloads or installs APKs. Old private updater cache files are removed.

Android enforces the package signing identity during installation. Preserve the
existing signing key and package ID so settings and pairings survive upgrades.
Builds 11 and 12 can install build 13 using their existing in-app downloader;
afterward updates use the browser. Play and upstream Preview builds retain their
own update implementations.

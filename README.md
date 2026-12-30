# InstaDMX

InstaDMX adds a conversation media gallery and file export for ordinary attachments. Select media from the chat toolbar, choose a destination folder, or use the fullscreen viewer’s media menu. View-limited attachments remain marked and are opened in the official Instagram app.

Settings also provides compact, standard and spacious inbox layouts, optional avatars, previews and timestamps, and an unread-only filter for loaded conversations. Older conversations can be loaded without clearing the filter.

InstaDMX is an independent AGPL-3.0 fork of [GoldRift/InstaDM](https://github.com/GoldRift/InstaDM). It retains upstream attribution and protocol behavior. Install the fork from [its own releases](https://github.com/Mikeyphw/InstaDMX/releases), not upstream APKs. The following original documentation and screenshots describe upstream; see [the fork roadmap](docs/roadmaps/instadmx.md) for differences. For signing, release evidence and device acceptance, see the [M09 release procedure](docs/roadmaps/instadmx.md#m09-signed-release-and-device-acceptance).

An Android Instagram Direct client with a Go protocol core.

[![License: AGPL-3.0](https://img.shields.io/badge/license-AGPL--3.0-blue.svg)](LICENSE)
[![Platform: Android](https://img.shields.io/badge/platform-Android-3DDC84.svg)](#requirements)
[![Go: 1.27](https://img.shields.io/badge/go-1.27-00ADD8.svg)](#requirements)

InstaDM is an unofficial Instagram DM client for Android. A Jetpack Compose app
sits on top of a Go core that talks the Instagram messaging protocol, so the
inbox, conversations, sending, and realtime delivery work without the official
app. It is still experimental.

Download the latest APK from the
[releases page](https://github.com/GoldRift/InstaDM/releases) and pick the file
for your phone. It runs on Android 7.0 and later, and most phones need
`arm64-v8a`.

> **Warning:** InstaDM is not affiliated with, endorsed by, or supported by
> Instagram or Meta. Third-party clients can violate Instagram's Terms of
> Service and may get an account restricted or banned.

## Contents

- [Features](#features)
- [Screenshots](#screenshots)
- [Requirements](#requirements)
- [Build](#build)
- [Releases](#releases)
- [Run](#run)
- [Sign in](#sign-in)
- [Command-line core](#command-line-core)
- [Repository layout](#repository-layout)
- [Development](#development)
- [Status and limitations](#status-and-limitations)
- [Disclaimer](#disclaimer)
- [License](#license)

## Features

### Android app

- Log in on Instagram's own page in a WebView. Passwords, 2FA prompts, and
  checkpoints never reach the app.
- The session is encrypted with a non-exportable Android Keystore key and kept in
  `noBackupFilesDir`, out of backups.
- Inbox with cached previews, avatars, unread badges, group attribution, and pull
  to refresh. It loads 20 conversations and fetches older ones as you scroll.
  Long-pressing a direct chat lets you pin, mute, block, or delete it, and
  deletions from other clients sync live.
- Message requests and spam folders live in the account menu. Requests suppress
  read receipts until accepted, and can be accepted into the inbox, deleted, or
  marked as spam; folder changes from other clients sync live. The same menu lists
  blocked accounts and lets you unblock them.
- Search for an account from the inbox and open its chat, even if you have never
  messaged it. Backing out without sending leaves no trace, because the thread
  joins the inbox only after the first message creates it.
- Tap the avatar or name in a direct chat's header to open a profile sheet with
  the account's name, verification, and friendship flags. The sheet keeps the
  inbox selection in place on wide screens.
- Per-chat nicknames set in Instagram replace the account name in a chat's
  header, member list, sender labels, and notifications. They are read-only
  here; setting or clearing one needs Instagram's own app.
- Chat themes can be picked per conversation from the chat header. The picker
  loads Instagram's theme catalog, applies the colors and background to the
  chat, and can return the chat to the default theme.
- Instagram Notes sit in a tray at the top of the inbox. Tap a note to reply
  to it, or tap your own bubble to post or delete your note. Turn Notes off
  in Settings to hide the tray completely.
- Tap an avatar in the inbox or search results, or in the account sheet, to open
  a zoomable photo popup.
- Each conversation pages 30 messages and keeps your place while older pages
  load.
- Send text, photos, videos, files, and voice notes, plus GIFs and stickers from
  the keyboard. A message appears at once, and a durable outbox row retries it
  with the same threading ID after a failure or a restart. Reactions, edits,
  unsends, pins, and read receipts also retry through the outbox.
- Share text, photos, videos, audio, or files into InstaDM from another app.
  Filter the inbox, pick one or more chats, add an optional note.
- Inline images, GIFs, stickers, videos, and shared reels, posts, and stories,
  with a full-screen viewer for attachments and shared Instagram media.
- Voice notes record on hold, lock on a slide up, and cancel on a slide left.
  They play with a waveform and seek on tap. Tap "View transcription" under a
  voice note to have Instagram transcribe it (after a one-time consent dialog).
- Replies by swipe or long-press, forwarding to one or more chats with a
  Forwarded label on forwarded bubbles, reactions by double-tap or long-press for
  the full set, edits with an on-demand history, unsend, and read receipts with
  seen ticks. A group receipt shows the pictures of the members who read the
  message. Tapping a quoted reply scrolls to the original message.
- Typing indicators, with sender pictures stacked beside them in groups. The app
  also tells Instagram when you type, unless typing signals are off.
- Online status in direct chats: a green dot on avatars for people active now,
  and an "Active now" or "Active X ago" subtitle in the chat header when their
  activity status is visible. The app reports your own active status while open
  and stops both sending and polling when backgrounded or when Show online
  status is turned off in Settings.
- Settings are grouped into Appearance, Privacy, Chats, Media, Notifications,
  and About, covering theme, presence, reaction and notes behavior, voice
  playback, media cache, background sync, previews, updates, and diagnostics.
  They stay on the device across logouts.
  The fork provides a staged visual editor, profile import/export, adaptive sync
  settings and configurable inbox appearance; changes apply only after confirmation.
- Read receipts can stay off while you read; sending a message still marks the
  thread read, so the app and Instagram agree on what you saw.
- Reaction activity entries such as "Liked a message" stay out of the
  transcript, since the reaction already shows on the message. The inbox preview
  and the notifications still mention them.
- Group and system entries render as centered notices rather than bubbles, with
  no actions and no sent or seen ticks. A failed send shows as a warning instead
  of as your own message.
- Search can start a group: pick 2 to 250 accounts, name it, and open it. A group
  header opens a sheet to rename the group, change or remove its photo, promote
  or demote admins, add accounts, remove members if you are an admin, and leave.
  Name, photo, membership, and admin changes from other clients update live.
- Share cards for posts, stories, reels, and pages: the preview sits on top and a
  tracking-free link underneath. A reel shared from a comment shows the commenter
  and comment between the cover and the link. Instagram links read `/reel/…`,
  `/p/…`, or `/stories/…`, and tapping the link strip still opens the full URL.
  Tapping a reel, post, or story cover resolves and opens its image or video in
  the viewer.
- Realtime delivery through a foreground `dataSync`/`remoteMessaging` service, so
  messages, edits, deletes, reactions, receipts, and typing arrive with the app in
  the background. The sync cursor and reconnection state persist encrypted across
  restarts so reconnects replay missed deltas from the saved `seq_id`, falling back
  to a mailbox refresh when Instagram requests a resnapshot. Notifications stack per
  conversation and carry Reply and Like
  actions, which go through the outbox and survive a restart. The open chat never
  notifies; a message in another chat shows a banner with the sender and a
  one-line preview.
- Material 3 Expressive with Material You colors, a two-pane inbox at 840 dp and
  wider, and TalkBack-friendly controls.
- Bounded storage: at most 10,000 messages per thread and a configurable 100/250/500/1024 MiB completed-media cache (default 250 MiB),
  with 8 MB image and 25 MB other uploads.

> **Note:** Android does not let a normal app keep a connection alive in the
> background, so instant delivery needs a foreground service, and every
> foreground service shows an ongoing notification. That notification reports the
> connection state (`Live` when connected) and carries a **Stop** action, which
> ends background delivery until you open the app again. To avoid it, set
> **Background sync** to **Periodic**: WorkManager then checks the inbox every 15
> minutes or more, and the open app still receives messages live. In InstaDMX,
> **Adaptive** adds a configurable standby interval and a rolling inactivity
> timeout. It keeps an active conversation responsive and returns to standby
> after inactivity. On Android 12+ an unattended service may not start; active
> background polling is best-effort (subject to WorkManager and power limits).

### Go core and CLI

- Validates and normalizes cookies, and exports rotated session cookies after a
  successful call.
- `mailbox`, `thread` (with older-page cursors), `send`, `send-media`, `send-new`,
  `media`, `mark-read`, `react`, `edit`, `unsend`, `mute`, `block`, `pin`,
  `add-members`,
  `remove-member`, `leave`, `create-group`, `edit-title`, `edit-avatar`,
  `remove-avatar`, `add-admins`, `remove-admins`, and `watch`.
- A durable CLI outbox (`outbox list/retry/remove`) that reuses the original OTID.
- An NDJSON `watch` stream that reconnects with backoff and stops on permanent
  errors.
- A JSON-only `gomobile` wrapper (`go-core/mobile`) that the app embeds as
  `igcore.aar`.

## Screenshots

Captured from the offline demo build on an API 37 emulator.

<!-- demo-screenshots:start -->

### Light

<table>
    <tr>
      <td align="center"><img src="docs/screenshots/light/01-inbox-light.png" width="220" alt="Inbox"><br><sub>Inbox</sub></td>
      <td align="center"><img src="docs/screenshots/light/02-chat-light.png" width="220" alt="Chat"><br><sub>Chat</sub></td>
      <td align="center"><img src="docs/screenshots/light/03-media-viewer-light.png" width="220" alt="Media viewer"><br><sub>Media viewer</sub></td>
      <td align="center"><img src="docs/screenshots/light/04-actions-light.png" width="220" alt="Message actions"><br><sub>Message actions</sub></td>
    </tr>
    <tr>
      <td align="center"><img src="docs/screenshots/light/05-voice-light.png" width="220" alt="Voice note"><br><sub>Voice note</sub></td>
      <td align="center"><img src="docs/screenshots/light/06-echo-light.png" width="220" alt="Send and reply"><br><sub>Send and reply</sub></td>
      <td align="center"><img src="docs/screenshots/light/07-edit-light.png" width="220" alt="Edit"><br><sub>Edit</sub></td>
      <td align="center"><img src="docs/screenshots/light/08-unsend-light.png" width="220" alt="Unsend"><br><sub>Unsend</sub></td>
    </tr>
    <tr>
      <td align="center"><img src="docs/screenshots/light/09-link-and-voice-light.png" width="220" alt="Links and voice"><br><sub>Links and voice</sub></td>
      <td align="center"><img src="docs/screenshots/light/10-group-light.png" width="220" alt="Group chat"><br><sub>Group chat</sub></td>
      <td align="center"><img src="docs/screenshots/light/11-media-cards-light.png" width="220" alt="Video, reel, view-once"><br><sub>Video, reel, view-once</sub></td>
      <td align="center"><img src="docs/screenshots/light/12-search-light.png" width="220" alt="Search"><br><sub>Search</sub></td>
    </tr>
    <tr>
      <td align="center"><img src="docs/screenshots/light/13-account-menu-light.png" width="220" alt="Account menu"><br><sub>Account menu</sub></td>
      <td align="center"><img src="docs/screenshots/light/14-settings-light.png" width="220" alt="Settings"><br><sub>Settings</sub></td>
      <td align="center"><img src="docs/screenshots/light/15-banner-light.png" width="220" alt="Banner for another chat"><br><sub>Banner for another chat</sub></td>
      <td align="center"><img src="docs/screenshots/light/16-music-and-location-light.png" width="220" alt="Music and live location"><br><sub>Music and live location</sub></td>
    </tr>
    <tr>
      <td align="center"><img src="docs/screenshots/light/17-pinned-messages-light.png" width="220" alt="Pinned messages"><br><sub>Pinned messages</sub></td>
      <td align="center"><img src="docs/screenshots/light/18-edit-history-light.png" width="220" alt="Edit history"><br><sub>Edit history</sub></td>
      <td align="center"><img src="docs/screenshots/light/19-group-members-light.png" width="220" alt="Group members"><br><sub>Group members</sub></td>
      <td align="center"><img src="docs/screenshots/light/20-mentions-light.png" width="220" alt="Mentions"><br><sub>Mentions</sub></td>
    </tr>
</table>

### Dark

<table>
    <tr>
      <td align="center"><img src="docs/screenshots/dark/01-inbox-dark.png" width="220" alt="Inbox (dark)"><br><sub>Inbox (dark)</sub></td>
      <td align="center"><img src="docs/screenshots/dark/02-chat-dark.png" width="220" alt="Chat (dark)"><br><sub>Chat (dark)</sub></td>
      <td align="center"><img src="docs/screenshots/dark/03-media-viewer-dark.png" width="220" alt="Media viewer (dark)"><br><sub>Media viewer (dark)</sub></td>
      <td align="center"><img src="docs/screenshots/dark/04-actions-dark.png" width="220" alt="Message actions (dark)"><br><sub>Message actions (dark)</sub></td>
    </tr>
    <tr>
      <td align="center"><img src="docs/screenshots/dark/05-group-dark.png" width="220" alt="Group chat (dark)"><br><sub>Group chat (dark)</sub></td>
      <td align="center"><img src="docs/screenshots/dark/06-settings-dark.png" width="220" alt="Settings (dark)"><br><sub>Settings (dark)</sub></td>
      <td></td>
      <td></td>
    </tr>
</table>

### Two-pane

<table>
    <tr>
      <td align="center"><img src="docs/screenshots/two-pane/01-two-pane-empty-light.png" width="430" alt="Two-pane inbox"><br><sub>Two-pane inbox</sub></td>
      <td align="center"><img src="docs/screenshots/two-pane/02-two-pane-chat-light.png" width="430" alt="Two-pane chat"><br><sub>Two-pane chat</sub></td>
    </tr>
</table>

<!-- demo-screenshots:end -->

## Requirements

- **Go 1.27.1+** for the core and CLI.
- **JDK 25** for the Gradle daemon; the wrapper pins the toolchain.
- **Android SDK** with `compileSdk` 37 and an NDK under `$ANDROID_HOME/ndk`.
  `minSdk` is 24 and `targetSdk` is 37.
- **`gomobile` and `gobind` on `PATH`:**

  ```bash
  go install golang.org/x/mobile/cmd/gomobile@latest
  go install golang.org/x/mobile/cmd/gobind@latest
  ```

- **adb** and a device or emulator for instrumented tests and real-account runs.

Toolchain versions are pinned in `gradle/libs.versions.toml` (Gradle 9.6,
AGP 9.4, Kotlin 2.2, Compose Material 3).

## Build

The Android AAR is generated locally and is not committed:

```bash
# 1. Compile the Go core into app/libs/igcore.aar
./scripts/build-android-aar.sh

# 2. Build the debug APK
./gradlew :app:assembleDebug
```

The APK lands in `app/build/outputs/apk/debug/app-debug.apk`. The debug APK is a
single universal build with all four gomobile ABIs and is about 93 MB.

To test a release-optimized build on a phone alongside an installed release, use
the `dev` build type (`io.github.mikeyphw.instadmx.dev`, labeled **InstaDMX Dev**). It
uses R8 shrinking like `release` and signs with your local debug keystore, so it
never replaces `com.goldrift.instadm` or needs the release keystore. Select the
`dev` build variant in Android Studio and press Run, or build a single-ABI
`arm64-v8a` APK from the terminal:

```bash
./scripts/build-dev.sh           # write build/dev/instadm-dev-<sha>-arm64-v8a.apk
./scripts/build-dev.sh --serve   # build and serve the APK over LAN with a QR code
./scripts/build-dev.sh --install # build, install over adb, and launch
```

`scripts/build-dev.sh` reuses `app/libs/igcore.aar` when Go sources have not
changed, and rebuilds only the requested ABI when they have. Pass `--host` or
`--port` to override the LAN address or TCP port for `--serve`.

For release, build the per-ABI APKs in one step:

```bash
./scripts/build-release.sh
```

It rebuilds the stripped AAR and writes one APK per ABI under
`app/build/outputs/apk/release/`, about 21 to 23 MB each. Without signing variables
the files are `app-<abi>-release-unsigned.apk`; with them they are
`app-<abi>-release.apk`. The normal release path is a version tag, which runs
the GitHub Actions workflow; see [Releases](#releases).

The AAR script strips Go debug info (`-trimpath -ldflags="-s -w"`), which cuts
about a third off each `libgojni.so`. To build a smaller AAR for one
architecture, pass `ABIS` (any of `armeabi-v7a`, `arm64-v8a`, `x86`, `x86_64`):

```bash
ABIS=arm64-v8a ./scripts/build-android-aar.sh
```

Pass `STRIP=0` to keep Go symbols when debugging native crashes. Plain
`./gradlew :app:assembleRelease` still produces a single universal APK; the
release script enables `-Pinstadm.abiSplits=true` for the per-ABI outputs.

The script defaults `ANDROID_HOME` to `$HOME/Android/Sdk` and picks the newest
NDK under `$ANDROID_HOME/ndk`.

## Releases

Pushing a `vX.Y.Z` tag runs `.github/workflows/release.yml`. It builds the
stripped AAR, signs the four APKs, and attaches
`instadm-<version>-<abi>.apk` plus `SHA256SUMS` and the `latest.json` update
manifest to the GitHub Release.
`versionName` is the tag without `v`; `versionCode` is
`major*10000 + minor*100 + patch` (for example `v1.2.3` becomes 10203). Do not
edit the version fields in `app/build.gradle.kts` for a release; the workflow
overrides them from the tag.

InstaDM can update itself from those releases. Once a day, and when you tap
Check for updates in Settings, it reads `latest.json`, downloads the APK for
your ABI straight into the system installer, and verifies its SHA-256 before
handing it over; the system then asks you to confirm the install. A found update
shows as a dot on the inbox profile picture and as a row in the account sheet,
where the download progress is shown. Android needs
"Install unknown apps" allowed for InstaDM once. Updates only work on builds
signed with the same release key, so a debug or demo build never offers one.

```bash
git tag v1.2.3
git push origin v1.2.3
```

The release body lists the `feat` and `fix` commits since the previous `v*`
tag under Markdown `## Features` and `## Fixes` headings; each entry keeps its
scope, for example `- chat: swipe an editable message left to start editing
it`. The update dialog shows the same notes as plain text. The tag message is
not used. Re-running the workflow keeps notes you edited on the release page.

Create the release keystore once and add it under Settings → Secrets and
variables → Actions:

```bash
keytool -genkeypair -v -keystore instadm-release.jks -alias instadm \
  -keyalg RSA -keysize 4096 -validity 10000
base64 -w0 instadm-release.jks   # INSTADM_KEYSTORE_BASE64
```

| Secret | Value |
| --- | --- |
| `INSTADM_KEYSTORE_BASE64` | base64 of the keystore |
| `INSTADM_KEYSTORE_PASSWORD` | keystore password |
| `INSTADM_KEY_ALIAS` | key alias |
| `INSTADM_KEY_PASSWORD` | key password |

The default PKCS12 keystore uses the keystore password for the key too: press
Enter at the key-password prompt and store the same value in both password
secrets. Different passwords require `-storetype JKS`, which is legacy.

Back up the keystore; a lost key means installed releases cannot be updated.
`x86` and `x86_64` are emulator builds. Debug and
release builds use different keys, so uninstall a debug build before installing
a release APK, which also deletes app data.

Run the workflow manually with a version to produce signed artifacts without
publishing. For a local signed build, export the same variables:

```bash
export INSTADM_KEYSTORE=instadm-release.jks INSTADM_KEYSTORE_PASSWORD=... \
  INSTADM_KEY_ALIAS=instadm INSTADM_KEY_PASSWORD=...
VERSION=1.0.0 ./scripts/build-release.sh -PversionCode=10000 -PversionName=1.0.0
```

## Run

```bash
./gradlew :app:installDebug
adb shell am start -n com.goldrift.instadm/.MainActivity
```

On first launch the app shows Instagram's login page. Once `sessionid`,
`csrftoken`, and `ds_user_id` exist, it validates them by loading the mailbox
and only then persists the encrypted session.

## Sign in

Normal use happens entirely in the app: the WebView is Instagram's own login UI,
so two-factor prompts and checkpoints behave as they do on the web.

For development and the runtime smoke test, debuggable builds also accept a
cookie file at the app-specific external path. It is read only when no encrypted
session exists, so replacing it after login requires clearing app data first:

```bash
adb shell mkdir -p /sdcard/Android/data/com.goldrift.instadm/files
adb push ~/.config/instadm/cookies.json \
  /sdcard/Android/data/com.goldrift.instadm/files/cookies.json
```

The debug cookie file is excluded from Android backup, and the encrypted session
is kept only in `noBackupFilesDir`.

## Command-line core

`go-core` is usable on its own for scripted checks and real-account testing:

```bash
cd go-core

go run ./cmd/igcli mailbox --cookies ~/.config/instadm/cookies.json
go run ./cmd/igcli thread <thread-id> --cookies ~/.config/instadm/cookies.json
go run ./cmd/igcli send <thread-id> "hello" --cookies ~/.config/instadm/cookies.json
go run ./cmd/igcli watch --cookies ~/.config/instadm/cookies.json
```

The CLI accepts a flat JSON cookie file, a Cookie-Editor style array, a raw
`Cookie` header, or `--cookies -` for stdin. See
[`go-core/README.md`](go-core/README.md) for every command, flag, output shape,
and the pinned upstream protocol dependency.

## Repository layout

| Path | Contents |
|---|---|
| `app/` | Android app, one Gradle module, Jetpack Compose. |
| `app/libs/igcore.aar` | Generated by `scripts/build-android-aar.sh`; not committed. |
| `go-core/igcore/` | Protocol calls and normalized JSON views. |
| `go-core/cmd/igcli/` | CLI dispatch and the file outbox. |
| `go-core/mobile/` | JSON-only gomobile API used by the app. |
| `go-core/fixtures/` | Synthetic, redacted mailbox and thread samples. |
| `scripts/` | AAR build, release notes, and demo screenshot automation. |

The app keeps Room as its source of truth; the Go core owns only session and
protocol state. `go-core` is a thin normalized layer over the pinned
[`mautrix-meta`](https://github.com/mautrix/meta) library and does not invent
endpoints or field names.

## Development

Go checks, from `go-core/`:

```bash
go build ./...
go vet ./...
go test ./...
```

Android checks, from the repository root:

```bash
./gradlew :app:testDebugUnitTest
./gradlew :app:lintDebug
./gradlew :app:connectedDebugAndroidTest   # needs a device/emulator
```

The runtime smoke test loads the mailbox, the first thread, and an older page,
then waits for a `connected` watch event. It skips when no cookie file exists:

```bash
./gradlew :app:connectedDebugAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.class=com.goldrift.instadm.GoBindingSmokeTest
```

CI only runs the tag-driven release workflow; these local checks remain the gate
for normal changes. `connectedDebugAndroidTest` may reinstall the app and clear
its external files, so real-account runs are more reliable when you install both
APKs, push the cookie file, and invoke the runner directly.

### Offline demo and screenshots

`scripts/demo-screenshots.sh` builds the offline demo app, runs it on the
`Medium_Phone_API_37.0` emulator, replaces the light, dark, and two-pane captures
in `docs/screenshots/`, and regenerates the screenshot gallery above. The block
between the `demo-screenshots` markers is generated; do not edit it by hand:

```bash
./scripts/demo-screenshots.sh
```

The demo is a separate build (`com.goldrift.instadm.demo`) with fictional
conversations, generated media, and no `INTERNET` permission. It has its own
storage sandbox, so it never reads a real session. The demo shares the app's
source, so UI and feature changes arrive on the next build; only new demo
content needs a change in `app/src/demo`. Build or install it directly with:

```bash
./gradlew :app:assembleDemo
adb install -r app/build/outputs/apk/demo/app-demo.apk
```

The screenshot suites live in `src/androidTestDemo/` and need the demo
instrumentation target, which the script passes automatically:

```bash
./gradlew :app:connectedDemoAndroidTest \
  -Pinstadm.testBuildType=demo \
  -Pandroid.testInstrumentationRunnerArguments.class=com.goldrift.instadm.demo.screenshots.DemoScreenshotTest
```

The test target defaults to `debug`, so the ordinary device tests and
`connectedDebugAndroidTest` are unchanged. The script leaves the latest demo APK
installed on the emulator when it finishes, and relinks the README gallery with
the newly captured files. `docs/screenshots/` is committed; the intermediate
device copy lives at `/sdcard/Download/instadm-demo`.

Please keep real cookies and unredacted captures out of issues and pull
requests; `go-core/fixtures/` holds synthetic samples only.

## Status and limitations

InstaDM works, but it is still early:

- Single account only. The inbox profile picture opens an account sheet that
  names the signed-in account and offers settings, the available update, and log
  out, which discards the session and clears the local cache; an expired session
  still needs a manual "log in again" tap. Account switching is out of scope.
- View-once photos and videos are deliberately never fetched; their bubbles point
  to the official app.
- Music shares show the artwork, track, and artist with an inline 30 second preview
  and a link to the artist profile. Live-location shares show a map snapshot that
  opens the phone's map app at the shared spot. Neither can be sent from the app. A
  live location does not update, and an ended share shows a stopped notice.
- Instagram can challenge or block an embedded browser. The login uses a desktop
  Chrome user agent because Instagram's mobile Bloks login page renders with a
  zero-height root in Android WebView.
- The protocol is unofficial and can change at any time, so features may break
  without a release.
- The shared protocol library is AGPL-3.0, so this project is too.

Open work is tracked in [ROADMAP.md](ROADMAP.md).

## Disclaimer

This project is provided for personal, educational use. It is not affiliated
with Instagram or Meta and comes with no warranty. You are responsible for how
you use it and for complying with Instagram's Terms of Service and any local law.
Using an unofficial client can result in account restrictions, so test with a
secondary account.

## License

InstaDM is licensed under the GNU Affero General Public License, version 3 or
later. See [`LICENSE`](LICENSE).

Third-party components and their licenses are listed in
[`THIRD_PARTY_NOTICES.md`](THIRD_PARTY_NOTICES.md).

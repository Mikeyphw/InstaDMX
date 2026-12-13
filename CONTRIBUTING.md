# Contributing to InstaDM

Issues and pull requests are welcome. InstaDM is experimental and talks to a
protocol it does not control, so small, focused changes are easier to review and
safer to merge.

## Reporting bugs

- Say what you did, what you expected, and what happened.
- Include the app version, Android version, and device or ABI when it matters.
- Paste logs and error text as text, not screenshots of text.
- Redact session cookies, `ds_user_id`, `mid.$` IDs, usernames, and phone
  numbers. Screenshots of a real inbox are rarely needed; reproduce with the
  demo build or describe the layout instead.

Never open an issue or pull request that contains a real `cookies.json` or an
unredacted protocol capture. `go-core/fixtures/` holds redacted samples;
`go-core/testdata/example-cookies.json` holds placeholders.

## Before you start

Building the app needs `gomobile`/`gobind` on `PATH`, because Gradle does not
compile Go. Run `./scripts/build-android-aar.sh` after any `igcore/` or `mobile/`
change.

## Making a change

- Work on a branch named `feat/<slug>`, `fix/<slug>`, `chore/<slug>`,
  `docs/<slug>`, or `test/<slug>`.
- Keep one logical change per commit and use Conventional Commits with a scope:
  `fix(chat): keep scroll position when prepending`. The scope is the area
  touched (`chat`, `inbox`, `search`, `data`, `media`, `ui`, `theme`,
  `go-core`, `demo`, `readme`, `roadmap`, `screenshots`), not a filename.
- Add a test that fails without your change. Existing seams are the `igcore`
  normalize layer, `ChatStore`, `Outbox`, `ProtocolMapper`, and `MediaPolicy`.
  Tests live at the JVM seam in `app/src/test` unless only a device can catch the
  bug; then add it under `app/src/androidTest` and say it is unrun.
- Write plain prose in docs and comments: active voice, short concrete
  sentences, no filler, no em dashes. Comment protocol quirks, workarounds, and
  invariants, not code that explains itself.
- Keep `README.md` and `go-core/README.md` current when behavior changes in a
  way a user can see.

## Checks

From `go-core/`:

```bash
go build ./... && go vet ./... && go test ./...
```

From the repository root:

```bash
./gradlew :app:testDebugUnitTest
./gradlew :app:assembleDebug
```

Rebuild the AAR first when Go sources changed. Do not run
`connectedDebugAndroidTest`, `:app:lintDebug`, or any real-account test unless
your change needs it, and mention in the pull request what you could not verify.

## Things that break easily

- **Room** is the UI source of truth and exported schemas are committed. Any
  entity change needs a version bump and a migration; there is no destructive
  fallback.
- **`Conversation.id`** is the short Instagram thread ID; `ChatMessage.id` stays
  a `String` (for example `mid.$...`).
- **The chat list** is a reversed `LazyColumn` with stable keys. Keying the
  scroll-to-newest effect on `messages.size` jumps the reader to the bottom when
  older pages load.
- **Attachment limits** are 8 MiB for images and 25 MiB for everything else in
  `MediaPolicy`.
- **`igcore`** wraps a pinned `mautrix-meta`. Confirm endpoints, field names,
  and document IDs against the pinned source instead of guessing.
- **UI code** calls `data/GoClient.kt`, never the generated `Client`.

## Demo build

The `demo` build type (`com.goldrift.instadm.demo`) is offline, fictional, and
never reads a real session. Keep demo hooks in `src/demo`; production screens
stay free of demo branches. Visible UI changes need matching updates in
`app/src/demo/.../DemoData.kt` and `DemoProtocol.kt`, and must work in airplane
mode.

Do not regenerate `screenshots/`. It is pinned to the latest release tag so the
README gallery matches the published APK. Screenshots are refreshed in the
release commit, right before the `v*` tag, with `./scripts/demo-screenshots.sh`.

## License

InstaDM is AGPL-3.0. By contributing you agree that your work ships under the
same license, and that you have the right to submit it. Third-party code and
assets must be compatible with AGPL-3.0 and added to
[`THIRD_PARTY_NOTICES.md`](THIRD_PARTY_NOTICES.md).

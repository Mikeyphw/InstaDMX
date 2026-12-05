# Roadmap

Open work in InstaDM, checked against what the pinned [`mautrix-meta`](https://github.com/mautrix/meta) Instagram protocol core in `pkg/instameow` provides. Delete an item when it lands. [`README.md`](README.md) and [`go-core/README.md`](go-core/README.md) describe what already works.

## Inbox and threads

- **Message requests and spam folders.** `instameow` lists `PENDING` and `SPAM` folders through `PaginateMailbox`, accepts requests through `AcceptMessageRequest`, declines or marks them as spam through `DeleteThread`, and receives folder changes through `UpdateThreadFolderEvent`. InstaDM stores `system_folder` and suppresses read receipts for requests, but has no message requests view, no accept or decline actions, and drops folder-change deltas.
- **Mute and pin threads in the Android app.** `go-core`, `mobile`, `igcli`, and `GoClient` already expose `SetMuted` and `SetPinned`, and muted threads stay silent in notifications and banners. Android has no UI to mute or pin a thread, the inbox query sorts by `last_activity_ms` without keeping pinned threads on top, and `igcore` does not forward `MuteThreadEvent` or `PinThreadEvent` deltas.
- **Delete threads.** `instameow` supports `DeleteThread` and `DeleteThreadEvent` deltas. InstaDM removes local rows when the viewer leaves a group, but neither `go-core` nor Android sends the delete mutation or applies the delta.

## Messages and media

- **Text formatting.** `mautrix-meta` supports bold, italic, strikethrough, inline code, code blocks, and blockquotes in both directions in `pkg/msgconv/textfmt`. InstaDM sends and renders plain text plus mentions and links.
- **Inline post and story media.** `instameow` provides `FetchMedia` for posts and reels and `FetchReel` for shared stories. InstaDM resolves shared reels inline with `FetchMedia`, while post and story shares stay as preview cards that open external links.
- **Forward messages and show forwarded labels.** `SendTextRequest` and `SendMediaRequest` accept `ForwardedFromThreadID` and `IsForwardedFromOwnMessage`, and incoming messages carry `IGDIsForwarded`. InstaDM neither forwards messages nor labels incoming forwarded messages.
- **Per-chat nicknames.** `ThreadInfo.Nicknames` carries custom nicknames set in a chat. InstaDM ignores them and shows account names only.
- **Expiring messages.** Incoming messages expose `ExpirationTimestampMS` and `ViewExpirationTimestampMS`. InstaDM does not track or hide expired messages.

## Sync and background

- **Resume realtime sync across restarts.** `instameow` supports `SetSeqID`, `DumpState`, `LoadState`, and `ResnapshotRequired` so reconnects catch up from the saved `seq_id` without a full bootstrap every time. InstaDM drops `ReconnectionStateUpdate` and does not persist `seq_id` across restarts, so each restart refetches from the newest page.

## App reliability

- **Retry non-send actions through the outbox.** The Room outbox retries text, media, and voice notes with the same OTID. Reactions, edits, unsends, pins, and read marks go out once.
- **Substring matching in local message search.** The FTS4 `unicode61` tokenizer cannot match infixes or trigrams, and the `LIKE` fallback folds ASCII case only.
- **Diagnostics export.** There is no in-app diagnostics screen or redacted log export, so bug reports start from `logcat`.

## Not planned

These are deliberate trade-offs, not pending work. Each one needs a change outside the scope InstaDM has set for itself.

- **Push delivery without a foreground service.** `instameow` implements Web Push through `RegisterPushNotifications` and Android FCM push through `RegisterNativePushNotifications`. InstaDM does not pursue either. FCM would replace the live socket, but it needs a native Instagram session, which Instagram only issues through its password login, and an FCM token registered under Instagram's own Firebase sender rather than one this app controls. Web Push still needs a live connection to a push service, so it would not remove the foreground service at all. The app keeps its cookie-only login: `RealtimeService` holds the DGW socket in **Live** mode and its ongoing notification is the price of instant delivery, while **Periodic** mode drops the socket for a 15+ minute WorkManager poll.

## Outside mautrix-meta or out of scope

These items are absent from `mautrix-meta` for Instagram, matching upstream [`ROADMAP.md`](https://github.com/mautrix/meta/blob/main/ROADMAP.md), or out of scope for InstaDM:

- **Presence and online status.** `mautrix-meta` does not implement presence.
- **Setting per-chat nicknames.** Upstream reads nicknames from thread info but has no mutation to edit them.
- **Polls.** `mautrix-meta` implements polls for Messenger only.
- **Sending locations or live location updates.** Upstream receives static map previews for shared locations, with no send or live-tracking path.
- **Setting disappearing message timers.** `mautrix-meta` does not implement setting disappearing timers for Instagram.
- **Marking a thread unread.** Upstream handles incoming `MarkUnreadEvent` deltas, which InstaDM already wires, but has no outbound mutation.
- **Voice and video calls.** Only call activity notices arrive in the transcript.
- **View-once media.** InstaDM deliberately never fetches view-once media; bubbles direct the reader to the official app.
- **Multi-account switching.** Out of scope for InstaDM.

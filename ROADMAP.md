# Roadmap

Open work in InstaDM, checked against what the pinned [`mautrix-meta`](https://github.com/mautrix/meta) Instagram protocol core in `pkg/instameow` provides. Delete an item when it lands. [`README.md`](README.md) and [`go-core/README.md`](go-core/README.md) describe what already works.

## Messages and media

- **Text formatting.** `mautrix-meta` supports bold, italic, strikethrough, inline code, code blocks, and blockquotes in both directions in `pkg/msgconv/textfmt`. InstaDM sends and renders plain text plus mentions and links.
- **Expiring messages.** Incoming messages expose `ExpirationTimestampMS` and `ViewExpirationTimestampMS`. InstaDM does not track or hide expired messages.
## App reliability

- **Substring matching in local message search.** The FTS4 `unicode61` tokenizer cannot match infixes or trigrams, and the `LIKE` fallback folds ASCII case only.

## Not planned

These are deliberate trade-offs, not pending work. Each one needs a change outside the scope InstaDM has set for itself.

- **Native login for app-only features.** InstaDM signs in on Instagram's own web login inside a WebView and then calls the cookie session that login issued, so to Instagram the app looks like a browser. That is the point: everything it sends is traffic the web client already sends. A native session (Instagram's app login) would unlock capabilities the web surface does not expose, such as fetching view-once media (see below) and native push (next item), but it means sending a different, app-only mix of endpoints, headers, and device identifiers. Instagram does not document which of those signals its risk checks count, and it does not tell an account which one tripped an action block, a challenge, or a ban. Getting one would leave no way to tell which caller caused it or how to stop it from recurring. The trade-off is accepted: InstaDM stays on the web surface and forgoes features that need a native session, including view-once media download.
- **Push delivery without a foreground service.** `instameow` implements Web Push through `RegisterPushNotifications` and Android FCM push through `RegisterNativePushNotifications`. InstaDM does not pursue either. FCM would replace the live socket, but it needs a native Instagram session, which Instagram only issues through its password login, and an FCM token registered under Instagram's own Firebase sender rather than one this app controls. Web Push still needs a live connection to a push service, so it would not remove the foreground service at all. The app keeps its cookie-only login: `RealtimeService` holds the DGW socket in **Live** mode and its ongoing notification is the price of instant delivery, while **Periodic** mode drops the socket for a 15+ minute WorkManager poll.

## Outside mautrix-meta or out of scope

These items are absent from `mautrix-meta` for Instagram, matching upstream [`ROADMAP.md`](https://github.com/mautrix/meta/blob/main/ROADMAP.md), or out of scope for InstaDM:

- **Setting per-chat nicknames.** Upstream reads nicknames from thread info but has no mutation to edit them.
- **Polls.** `mautrix-meta` implements polls for Messenger only.
- **Sending locations or live location updates.** Upstream receives static map previews for shared locations, with no send or live-tracking path.
- **Setting disappearing message timers.** `mautrix-meta` does not implement setting disappearing timers for Instagram.
- **Marking a thread unread.** Upstream handles incoming `MarkUnreadEvent` deltas, which InstaDM already wires, but has no outbound mutation.
- **Voice and video calls.** Only call activity notices arrive in the transcript.
- **View-once media.** InstaDM deliberately never fetches view-once media; bubbles direct the reader to the official app. Fetching it needs a native session, which InstaDM does not pursue (see Not planned).
- **Multi-account switching.** Out of scope for InstaDM.

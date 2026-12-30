# go-core — Instagram protocol lab

The desktop protocol lab for the Instagram DM implementation: a CLI that validates
exported Instagram cookies, lists DM threads, reads recent messages, sends text and
images/files,
adds/removes reactions, edits and unsends messages, marks threads read, downloads
attachments, mutes/pins/deletes threads, sets chat themes, manages group members and admins, creates groups,
renames them, sets or removes group photos, starts new DMs by recipient FBID, persists
pending sends in a local outbox, and watches the DGW realtime stream.

The Android app embeds this core through the gomobile wrapper in `mobile/`, which
`scripts/build-android-aar.sh` compiles into `app/libs/igcore.aar`.

## Upstream dependency

The protocol implementation comes from
[`go.mau.fi/mautrix-meta`](https://github.com/mautrix/meta), pinned to a specific
upstream release:

```text
v0.2612.0
```

`mautrix-meta` is AGPL-3.0. If this code is distributed, the corresponding source and
license notices must be provided.

The upstream module pins a patched `req` fork. Go ignores `replace` directives from
dependency modules, so `go.mod` repeats that replacement explicitly. Do not remove it;
without it, stock `req` fails to compile against the pinned `quic-go` version.

## Requirements

- Go 1.27.1 or newer
- A secondary Instagram account. Do not test with a primary account.
- Cookies exported from a browser session logged in to `instagram.com`.

## Cookie export

The CLI accepts any of these formats:

1. Flat JSON:

   ```json
   {
     "sessionid": "...",
     "csrftoken": "...",
     "ds_user_id": "123456789",
     "mid": "...",
     "ig_did": "...",
     "rur": "...",
     "shbid": "...",
     "shbts": "..."
   }
   ```

2. A Cookie-Editor style JSON array (`[{"name": "...", "value": "..."}]`).

3. A raw `Cookie` header:

   ```text
   sessionid=...; csrftoken=...; ds_user_id=...
   ```

Required cookies are `sessionid`, `csrftoken`, and `ds_user_id`. The optional routing
cookies should be included when the exporter provides them.

Store real cookie files outside this repository, for example:

```text
~/.config/instadm/cookies.json
```

with permissions `0600`. `cookies*.json` is gitignored. The tracked example is
`testdata/example-cookies.json` and contains placeholders only. The CLI never prints
cookie values; keep `--log-level debug` off when sharing output, because the upstream
library is more verbose at that level.

## Usage

```bash
cd go-core

# List DM threads
go run ./cmd/igcli mailbox --cookies ~/.config/instadm/cookies.json

# Cap the newest page, then read the older page it reports a cursor for
go run ./cmd/igcli mailbox --cookies ~/.config/instadm/cookies.json --limit 20
go run ./cmd/igcli mailbox --cookies ~/.config/instadm/cookies.json --after <end-cursor>

# Machine-readable output for a fixture
go run ./cmd/igcli mailbox --cookies ~/.config/instadm/cookies.json --json > /tmp/mailbox.json

# Paste a Cookie header directly
go run ./cmd/igcli mailbox --cookie-header "sessionid=...; csrftoken=...; ds_user_id=..."

# Read cookies from stdin
cat ~/.config/instadm/cookies.json | go run ./cmd/igcli mailbox --cookies -

# Read the newest 20 messages in a thread
# Use the short "id" field from mailbox --json as the thread ID.
go run ./cmd/igcli thread <thread-id> --cookies ~/.config/instadm/cookies.json

# Read a smaller page
go run ./cmd/igcli thread <thread-id> --cookies ~/.config/instadm/cookies.json --limit 5

# Machine-readable thread output
go run ./cmd/igcli thread <thread-id> --cookies ~/.config/instadm/cookies.json --json > /tmp/thread.json

# Load an older page using the oldest_cursor from the previous page
go run ./cmd/igcli thread <thread-id> --after <cursor> --limit 20 --cookies ~/.config/instadm/cookies.json

# Send a text message to an existing thread
go run ./cmd/igcli send <thread-id> "hello from igcli" --cookies ~/.config/instadm/cookies.json

# Forward a text message from another thread (pass its long thread_id)
go run ./cmd/igcli send <thread-id> "forwarded text" --forwarded-from <long-thread-id> --cookies ~/.config/instadm/cookies.json

# Send with an explicit OTID (for retries/reconciliation)
go run ./cmd/igcli send <thread-id> "hello" --otid 1792364344000123 --cookies ~/.config/instadm/cookies.json

# Retry transient failures with the same OTID
go run ./cmd/igcli send <thread-id> "hello" --retry 3 --cookies ~/.config/instadm/cookies.json

# Persist a send in the outbox, then retry pending sends later
go run ./cmd/igcli send <thread-id> "hello" --outbox ~/.cache/instadm/outbox.json --cookies ~/.config/instadm/cookies.json
go run ./cmd/igcli outbox list --path ~/.cache/instadm/outbox.json
go run ./cmd/igcli outbox retry --path ~/.cache/instadm/outbox.json --cookies ~/.config/instadm/cookies.json
go run ./cmd/igcli outbox remove --path ~/.cache/instadm/outbox.json --id <otid>

# Edit one of your own text messages
go run ./cmd/igcli edit <thread-id> <message-id> "updated text" --cookies ~/.config/instadm/cookies.json

# Remove one of your own messages for everyone
go run ./cmd/igcli unsend <thread-id> <message-id> --cookies ~/.config/instadm/cookies.json

# Start a DM with a recipient FBID (from mailbox thread_key or participant fbid)
go run ./cmd/igcli send-new <recipient-fbid> "hello" --cookies ~/.config/instadm/cookies.json

# Find accounts by username or name (prints each result's fbid for send-new)
go run ./cmd/igcli search "maya" --cookies ~/.config/instadm/cookies.json

# Upload and send an image or file
go run ./cmd/igcli send-media <thread-id> ./photo.png --cookies ~/.config/instadm/cookies.json

# List the attachments on a message
go run ./cmd/igcli media <thread-id> <message-id> --cookies ~/.config/instadm/cookies.json

# Download the first attachment
go run ./cmd/igcli media <thread-id> <message-id> --save /tmp/photo.png --cookies ~/.config/instadm/cookies.json

# Download a specific attachment from a multi-media message
go run ./cmd/igcli media <thread-id> <message-id> --part 1 --save /tmp/video.mp4 --cookies ~/.config/instadm/cookies.json

# Mark a thread read up to its newest message
go run ./cmd/igcli mark-read <thread-id> --cookies ~/.config/instadm/cookies.json

# Mark read up to a specific message
go run ./cmd/igcli mark-read <thread-id> --message-id <message-id> --cookies ~/.config/instadm/cookies.json

# Add and remove a reaction
go run ./cmd/igcli react <thread-id> <message-id> "❤" --cookies ~/.config/instadm/cookies.json
go run ./cmd/igcli react <thread-id> <message-id> "❤" --remove --cookies ~/.config/instadm/cookies.json

# Mute forever, then unmute
go run ./cmd/igcli mute <thread-id> --seconds -1 --cookies ~/.config/instadm/cookies.json
go run ./cmd/igcli mute <thread-id> --seconds 0 --cookies ~/.config/instadm/cookies.json

# Pin and unpin
go run ./cmd/igcli pin <thread-id> --cookies ~/.config/instadm/cookies.json
go run ./cmd/igcli pin <thread-id> --off --cookies ~/.config/instadm/cookies.json

# Block and unblock an account by IG user ID
go run ./cmd/igcli block <user-ig-id> --cookies ~/.config/instadm/cookies.json
go run ./cmd/igcli block <user-ig-id> --unblock --cookies ~/.config/instadm/cookies.json

# Notes: list the tray, post a note (replaces your active one), delete by tray item ID
go run ./cmd/igcli notes --cookies ~/.config/instadm/cookies.json
go run ./cmd/igcli note-create "hello" --cookies ~/.config/instadm/cookies.json
go run ./cmd/igcli note-delete <tray-item-id> --cookies ~/.config/instadm/cookies.json

# Delete a thread from your inbox, or accept a message request
go run ./cmd/igcli delete-thread <thread-id> --cookies ~/.config/instadm/cookies.json
go run ./cmd/igcli accept-request <thread-id> --cookies ~/.config/instadm/cookies.json

# List message requests or spam folders
go run ./cmd/igcli mailbox --folder pending --cookies ~/.config/instadm/cookies.json
go run ./cmd/igcli mailbox --folder spam --cookies ~/.config/instadm/cookies.json

# Add members to a group (by IG user ID), remove a member (requires admin), or leave
go run ./cmd/igcli add-members <thread-id> <user-ig-id> [<user-ig-id>...] --cookies ~/.config/instadm/cookies.json
go run ./cmd/igcli remove-member <thread-id> <user-ig-id> --cookies ~/.config/instadm/cookies.json
go run ./cmd/igcli leave <thread-id> --cookies ~/.config/instadm/cookies.json

# Create a group from at least two recipient FBIDs, optionally naming it
go run ./cmd/igcli create-group <recipient-fbid> <recipient-fbid> [<recipient-fbid>...] --title "Design crew" --cookies ~/.config/instadm/cookies.json

# Rename a group, set its photo from a local image, or clear the photo
go run ./cmd/igcli edit-title <thread-id> "New name" --cookies ~/.config/instadm/cookies.json
go run ./cmd/igcli edit-avatar <thread-id> ./group.png --cookies ~/.config/instadm/cookies.json
go run ./cmd/igcli remove-avatar <thread-id> --cookies ~/.config/instadm/cookies.json

# Grant or revoke admin permissions (by IG user ID); the viewer must be an admin
go run ./cmd/igcli add-admins <thread-id> <user-ig-id> [<user-ig-id>...] --cookies ~/.config/instadm/cookies.json
go run ./cmd/igcli remove-admins <thread-id> <user-ig-id> [<user-ig-id>...] --cookies ~/.config/instadm/cookies.json

# Signal typing, then stopped typing
go run ./cmd/igcli typing <thread-id> --cookies ~/.config/instadm/cookies.json
go run ./cmd/igcli typing <thread-id> --off --cookies ~/.config/instadm/cookies.json

# Watch DGW events until Ctrl-C
go run ./cmd/igcli watch --cookies ~/.config/instadm/cookies.json

# Watch for 30 seconds, only one thread, machine-readable NDJSON
go run ./cmd/igcli watch --duration 30s --thread <thread-id> --json --cookies ~/.config/instadm/cookies.json

# Persist seq_id and reconnection configs across watch restarts (0600)
go run ./cmd/igcli watch --state ~/.cache/instadm/watch-state.json --cookies ~/.config/instadm/cookies.json
```

Flags:

| Flag | Description |
|---|---|
| `--cookies <path>` | Cookie file, or `-` for stdin |
| `--cookie-header <raw>` | Raw Cookie header |
| `--json` | Normalized JSON instead of a table |
| `--log-level <level>` | `error`, `warn` (default), `info`, `debug` |
| `--timeout <duration>` | Network timeout, default `90s`; bootstrap timeout for `watch` |
| `--limit <n>` | Thread messages to fetch, 1–100, default `20` |
| `--after <cursor>` | `thread`: load older messages after this cursor |
| `--reply-to <message-id>` | `send`, `send-media`: reply to an existing message |
| `--otid <otid>` | `send`, `send-new`, `send-media`, `edit`, `create-group`: reuse a specific offline threading ID |
| `--title <title>` | `create-group`: apply a name after the group is created |
| `--retry <n>` | `send`: retry transient failures with the same OTID, default `0` |
| `--outbox <path>` | `send`, `send-media`: persist pending sends in this JSON file |
| `--voice` | `send-media`: upload the audio file as a voice note |
| `--waveform <json>` | `send-media --voice`: JSON array of voice amplitudes (0..1) |
| `--path <path>` | `outbox`: outbox JSON file |
| `--id <otid>` | `outbox retry`/`remove`: select one pending OTID |
| `--message-id <id>` | `mark-read`: mark read up to this message, default newest |
| `--remove` | `react`: remove the reaction instead of adding it |
| `--seconds <n>` | `mute`: -1 forever, 0 unmute, or a positive duration, default `-1` |
| `--unblock` | `block`: unblock the account instead of blocking it |
| `--off` | `pin`: unpin instead of pin; `typing`: send stopped typing |
| `--spam` | `delete-thread`: move future message requests from this sender to spam |
| `--save <path>` | `media`: download the selected attachment to this file |
| `--part <n>` | `media`: attachment index to download, default `0` |
| `--duration <duration>` | `watch`: stop after this duration, default `0` (until interrupted) |
| `--thread <thread-id>` | `watch`: only print events for this thread |
| `--state <path>` | `watch`: persist `seq_id` and reconnection state (`0600`) across restarts |

`IG_COOKIES` may contain a raw header or JSON cookie input instead of passing a flag.

For the `thread` command, flags may be placed before or after `<thread-id>`, but do not
split them across both positions (the Go flag parser stops at the first positional
argument).

## What the output contains

The default table shows the viewer, `seq_id`, and one row per thread: short thread ID,
thread FBID, title, last activity, folder, and flags (`unread`, `muted`, `pinned`,
`group`).

`--json` adds the long thread ID, thread key, subtype, and participants. Threads also
carry `avatar_url`: the group's custom image, or the other person's profile picture for a
one-to-one chat. Each participant has its own `avatar_url` (used for group avatar
collages when the group has no custom image), an `is_viewer` flag, and a `nickname`
when Instagram stores a chat-specific name for them. The `viewer`
object also carries `avatar_url` for the logged-in account's own picture. Instagram's CDN
URLs are signed and expire, so refresh the mailbox before relying on them. The output
contains no cookies or bootstrap tokens, but it still contains account and contact
metadata (names, usernames, thread IDs). Treat fixture files as personal data and keep
them out of version control unless they have been redacted.

Each thread also carries `last_message`, the newest stub Instagram includes in the
mailbox. It is enough for an inbox preview (`id`, `timestamp_ms`, `kind`, `text`,
`snippet`, `sender_fbid`, `sender_name`, `is_from_viewer`) but it is not full message
history: the inbox omits attachments and other fields, so the app must fetch the thread
before showing it as a chat bubble. The stub deliberately has no media URLs because they
are signed and expire.

The `thread` table shows the thread metadata followed by one row per message: local
timestamp, sender (`me` for your own messages), content kind, and text. Sender names use
the participant's chat nickname when one is set. Messages are printed oldest-to-newest. Media is represented as `[image]`, `[video]`, `[sticker]`, and
so on. `--json` adds message IDs, offline threading IDs, sender FBIDs, a `seen` flag on
the viewer's messages, and `has_more_older`/`oldest_cursor` for the next pagination
step. It also includes `read_receipts` with each participant's FBID, watermark, and
`from_viewer` flag. The viewer's own receipt only means the viewer read the thread; it
never produces a `seen` flag. Media messages also get a `media` array with attachment
FBIDs, full and preview CDN URLs, dimensions, and duration where available. Native reel,
post, and story shares are normalized as `kind=reel`, `kind=post`, and `kind=story` with
matching media items carrying `target_id`, `target_url`, and `shortcode` (when present)
so clients can resolve the underlying image or video on demand. When the payload
omits `target_id`, the numeric media ID is decoded from the public URL shortcode; a
reel shared from a comment also carries the commenter in `title` and the comment in
`subtitle`. External-page shares and shares with no resolvable media ID stay as a
`link` media item whose `url` is the target. A share with no URL (for example Instagram's expired-story
placeholder) keeps its kind with an `-unavailable` suffix (`kind=story-unavailable`) and
uses the XMA eyebrow/caption text (`"Shared X's story"`, `"Story unavailable"`) as the
message body, so clients can render a notice instead of an empty bubble; `media_count`
stays `0`. Admin activity entries are `kind=admin`, except observed top-level
`content_type` subtypes: `GROUP_THREAD_CREATED_XMAT` is `kind=admin-group`,
`REACHABILITY_SETTINGS_ONE_WAY_SEND_XMAT` is `kind=admin-restricted`, and a
`*CALL_XMAT` content type is `kind=call`. Like/reaction logs are
`kind=reaction-log` and keep their text so clients can preview and notify on them
without drawing a bubble. The message's top-level `content_type` is preserved in the
output; unknown admin subtypes stay `kind=admin`, so clients should treat every admin
kind as an activity notice and must not parse the text for the activity type.
View-once and replayable ("raven") attachments instead carry
`view_once: true` plus `view_mode` (`viewed`, `replayed`, or `unknown`) and omit every CDN URL.
The mode describes the sender policy, not actual remaining views or media availability.
Only an explicit keep-in-chat mode is normalized as ordinary media. Unknown modes and
missing restricted attachments stay as metadata-only notices; allowed views belong to the official app. Replies carry
`replied_to_message_id` plus a `replied_to_message` snapshot (ID, sender, kind, text, and
media count) so a client can render the quote without loading the original.
CDN URLs are sensitive and expire; do not put them in shared fixtures.

A music share (`MUSIC_STICKER_XMA`) is `kind=music` with one media item whose `type`
is `music`. Its `url` is Instagram's 30 second preview download, an mp4 file that holds
AAC audio, `preview_url` is the track artwork, `target_url` is the artist profile link,
`title` is the track, and `subtitle` is the artist. The payload has no full track. When
Instagram sends neither a preview nor artwork, the message carries the track name as
text instead. A live-location share stays a normal XMA link and keeps `kind=link`. Its
`url` and `target_url` are an `instagram://live_location/?latitude=..&longitude=..`
deep link that only the official app opens, and `preview_url` is a static map image, so
a client can show the map and offer its own map link. When the share ends, Instagram
edits the same message to a placeholder with no media, and clients label it as ended.

Use `thread --after <cursor>` with the previous page's `oldest_cursor` to fetch older
messages. The older-page output uses the same message table and prints the next cursor.
The page is returned oldest-to-newest, and all messages are older than the previous
page's oldest message.

One ID detail: the viewer's `fbid` in the mailbox is the profile ID from
`PolarisViewer`, while message senders use the internal EIMU ID. `is_from_viewer` uses
the EIMU ID, so the two numbers can differ for the same account.

The `send` result includes the thread ID, canonical message ID, OTID, timestamp, and the
sent text. Keep the OTID if a send times out; re-running with the same `--otid` is safer
than generating a new one. `--retry` retries transient failures with that same OTID.
Permanent errors (expired session, challenge, checkpoint, rate limit) are not retried.
`send` only targets existing threads; `send-new` uses the new-DM path described below.

`send` and `send-media` accept `--outbox <path>`. The command writes a pending record
before any network I/O, removes it after a successful send, and leaves it in place on
failure with an incremented attempt count and the last error. The record keeps the same
OTID, so `outbox retry` is safe to run after a timeout or process death. Media records
store an absolute file path rather than copying the file; keep that file in place until
the pending send is resolved. The outbox JSON contains message text and file paths, is
written with mode `0600`, and uses an advisory lock plus atomic replace. It is intended
for Unix hosts; the Android app will use Room instead.

`outbox list` prints pending sends, `outbox retry` tries them in creation order (or one
with `--id`), and `outbox remove` discards one. A failed retry stays in the outbox and
the command exits non-zero after processing the rest. The same OTID is reused on every
retry, so a send that reached Instagram before the local failure should not duplicate.

`send-new` sends text with `ig_thread_igid = null` and
`recipient_igids = ["<recipient-fbid>"]`. Get the recipient FBID from a mailbox
thread's `thread_key` or a participant's `fbid`. The server may reuse an existing
thread; after sending, the command tries to resolve the thread from the mailbox and
prints its short ID and title. With the test account's existing contact this reused the
existing thread, so a truly brand-new recipient is still untested. A new DM cannot be
recorded in the outbox yet, because the outbox keys records by an existing thread ID.

`send-media` uploads a local file through the web upload endpoint, then sends the
resulting attachment ID to an existing thread. It prints the message ID, attachment
FBID, filename, detected MIME type, byte size, OTID, and timestamp. Images are limited
to 8 MiB and other files to 25 MiB; these are client-side limits. MIME type is detected
from the file contents, with an extension fallback. The upload path is image/file first;
the Android-only video fallback for accounts that reject web video uploads is not
implemented. Web upload has been accepted for PNG, JPEG, and MP4 in testing. Captions
are not supported, matching the send mutation; send text separately.

Pass `--voice` to upload an audio file with the `voice_clip` marker so Instagram renders
a voice note instead of a generic audio attachment. `--waveform <json>` supplies a JSON
array of amplitudes in the 0..1 range, uploaded as `voice_clip_waveform_data` with a
sampling frequency of 9. The waveform is optional; without it the note still plays,
just with a flat waveform. Voice uploads must be audio MIME types and share the 25 MiB
cap. The upload fields mirror `mautrix-meta`'s voice path; payload construction is
unit-tested, and the live send path is exercised through the Android app.

`media` lists the attachments on one message. With `--save`, it downloads the selected
`--part` (default `0`) to a file. The command re-queries the message first, so the CDN
URL is fresh; if the CDN rejects the URL with HTTP 403, it re-queries once and retries.
Download URLs expire, so re-run the command instead of storing a URL long-term.
Downloads are capped at 25 MiB and written with mode `0600`; shared reels, posts, and
stories use a 100 MiB cap. It supports images, video, audio, GIFs, stickers, multi-media
messages, and shared reels, posts, and stories. Shared Instagram items only carry a
preview in the DM payload, so `--save` resolves fresh media on demand: posts and reels
through `FetchMedia` (`/api/v1/media/<id>/info/`, selecting the shared slide when
`carousel_share_child_media_id` is in `target_url`), and stories through `FetchReel`
(`/api/v1/feed/reels_media/`, falling back to `FetchMedia` when no `reel_id` is present).
For video, the largest rendition up to 1080p is preferred, with a smaller fallback when
every rendition is larger; photo posts and photo stories pick the largest image candidate.
External link shares and shares with no resolvable media ID or shortcode are listed
with their target URL but cannot be downloaded as media; `--save` returns an error. The source bytes may be
recompressed by the CDN, so compare decoded pixels rather than file hashes. Both listing
and downloading search the newest 100 messages unless a recently loaded thread page
already contains the message; older media messages need a paginated lookup in a later
pass. The Android app persists each shared item's media ID, shortcode, and share URL and
uses the mobile `downloadSharedMedia` call instead, so it can open reels, posts, and
stories without re-querying the thread. A CDN 403 causes one cache-bypassing refresh and
retry. View-once media is listed but cannot be downloaded; `--save` returns an error
directing the user to the Instagram app.

`mark-read` resolves the short thread ID to the long thread ID required by read
receipts, selects the newest message (or `--message-id`), sends the initial read
mutation, then sends the validation mutation with the message timestamp. It prints the
short and long thread IDs, message ID, timestamp, and whether Instagram validated the
read. The CLI is stateless, so it does not persist a local read watermark; the Android
app does. A recently loaded thread page is reused for the long ID and target metadata,
so the Android caller can mark a message read without a second thread query. A specific
`--message-id` must be within the newest 100 messages when no cached page has it.

`edit` replaces the text of one of your own messages. Instagram enforces a 15-minute
edit window and a maximum of five edits per message; violations fail at the server. The
mutation sends `target_item_id: ""`, the new body, a new OTID, and the target IG message
ID. The result includes the thread, message, OTID, timestamp, and new text. Inbound
edits arrive as `message.edit` deltas, and thread/page queries expose Instagram's
`slide_edit_history` as normalized `edit_history` entries and `edited_at_ms` on each
`MessageView`.

`unsend` removes one of your own messages for everyone. Instagram requires the long
thread ID for the unsend mutation, so the command resolves the short ID through a thread
query first. It prints both thread IDs, the message ID, and the server's `unsent` flag.
Inbound deletes arrive as `message.delete` deltas. The CLI does not keep local rows; the
Android app should mark the row deleted and keep a tombstone so a late delta or backfill
does not resurrect it. Unsend only applies to your own messages.

`mute` sets the thread's mute state using `mute_seconds`: `-1` mutes forever, `0`
unmutes, and a positive value mutes for that many seconds. `pin` pins the thread, and
`pin --off` unpins it. `delete-thread` hides the thread from your inbox (pass `--spam` to
route future requests from that sender to spam). All three use the short thread ID and
report the state returned by the server. The mailbox output exposes mute and pin state as
`is_muted` and `is_pinned`, and `watch` emits `thread.mute`, `thread.pin`, and
`thread.delete` deltas when another client changes them.

`block` blocks or unblocks an account using its Instagram user ID (`ig_id` from `search`
output, not a thread ID or FBID). `--unblock` reverses a block. It reports `ig_id` and
the resulting `blocked` state; the CLI keeps no local blocked-user list.

`add-members`, `remove-member`, and `leave` manage group thread membership using the
short thread ID. `add-members` and `remove-member` take Instagram user IDs (`ig_id`
from `search --json` or `thread --json`), not FBIDs. Instagram requires group admin
permissions to remove another member. `thread --json` exposes `admin_user_ids`,
`viewer_is_admin`, and each participant's `is_admin` flag from `IGDThreadDetailQuery`.

`create-group` takes 2 to 250 recipient FBIDs, generates an OTID, and resolves the new
thread through a mailbox reload. The create mutation has no title field, so `--title`
runs a follow-up `EditGroupTitle`; if the rename fails after the group exists, the result
keeps the new thread and reports `title_error` instead of inviting a duplicate create.
`edit-title`, `edit-avatar`, `remove-avatar`, `add-admins`, and `remove-admins` use the
short thread ID and require the viewer to be a group admin where Instagram enforces it.
Admins are named by IG user ID, matching membership changes.

`watch` emits `member.join`, `member.leave`, and `admin.change` deltas when group
membership or admin permissions change. Renames and photo changes arrive as
`thread.name` (`thread_title`) and `thread.image` (`thread_image_url`; the field is
omitted when the photo was removed).

`typing` sends one typing signal over the mqttbypass socket: `typing <thread-id>` marks
you as typing and `--off` clears it. Instagram drops the state after a few seconds, so a
client re-sends it while the viewer keeps typing and sends `--off` on send or after about
six idle seconds. The command opens the DGW socket for the single signal; `watch` keeps
the socket open and receives typing from other people through the streamcontroller
subscription, printed as `typing participant=<ig user id>` (or `stopped typing`) and as
`activity_status` in `--json` output. A received typing event addresses the thread by its
long thread ID (`long_thread_id` in `--json`, the `thread_id` field of a thread view), not
the short chat ID, and names the sender by IG user ID (`participant_ig_id`) rather than
FBID. Both typing sockets belong to the same client as the watch connection, so
`mobile.SetTypingJSON` requires a running `StartWatch`.

`watch` also keeps a presence socket open. Callers register the FBIDs they care
about with `RequestPresence` (or `mobile.RequestPresenceJSON`); Instagram then
pushes `presence` events carrying `participant_fbid`, `presence_status` (2
means active now, 0 inactive), and `last_active_seconds`. Someone who hid their
activity status never arrives, so absence means unknown, not offline.

`react` adds or removes one reaction on a message. Instagram allows one reaction per
sender per message, so adding a different emoji replaces the previous one. The target
message ID is the IG message ID from `thread --json`. Message JSON now also includes a
`reactions` array with emoji, sender FBID, timestamp, and `is_from_viewer`. Reaction
deltas carry `reaction`, `participant_fbid`, and `from_viewer` so a client can replace
the same sender's previous emoji and ignore its own optimistic echo. Removal deltas may
omit the emoji; the CLI always sends the emoji you provide.

The `watch` human output prints connection state, new messages, edits, deletes,
reactions, read receipts, and typing signals. Read receipts include the participant FBID in human
output, while `--json` adds `participant_fbid` and `from_viewer` (the viewer's own
read state must not be rendered as a seen tick). `--json` emits one JSON object per
line (NDJSON). Message text is included in both forms, so treat watch output as
sensitive. `seq_id` and `sync.state` events are included in JSON (without bootstrap
tokens) and omitted from human output to avoid noise. Pass `--state <path>` to persist
the cursor and reconnection configs (`0600`) so restarts resume from the saved `seq_id`
without a full bootstrap; a `resnapshot` clears the file and triggers a fresh bootstrap.
The reconnect loop uses exponential backoff from 1 second to 30 seconds,
resets after a stable 30-second connection, and retries transient bootstrap failures.
Expired-session, challenge, checkpoint, and rate-limit errors are returned instead of
retried forever.

## Mobile wrapper

`mobile/` is a JSON-only wrapper designed for `gomobile bind`. The request/response
methods return normalized JSON strings, and realtime events are JSON strings delivered
through a small callback interface.

```go
client, err := mobile.New(cookieJSON)
defer client.Close()

mailboxJSON, err := client.MailboxJSON(20, 90)
pageJSON, err := client.MailboxPageJSON(cursor, 20, 90)
threadJSON, err := client.ThreadJSON(threadID, 20, "", 90)

client.StartWatch(callback) // callback.OnEvent(eventJSON) on a Go-owned thread
defer client.StopWatch()
```

| Method | Purpose |
|---|---|
| `New(cookiesJSON)` | Parse cookies and create a client |
| `ExportCookiesJSON()` | Current cookie jar as flat JSON, for encrypted session persistence |
| `Version()` | Pinned protocol version |
| `MailboxJSON(timeoutSeconds)` | Inbox and viewer JSON |
| `FolderPageJSON(folder, cursor, limit, timeoutSeconds)` | Folder page JSON (`INBOX`, `PENDING`, or `SPAM`) |
| `ThreadJSON(threadID, limit, afterCursor, timeoutSeconds)` | Newest page, or older page when `afterCursor` is set |
| `SearchUsersJSON(query, timeoutSeconds)` | Account search result JSON (`fbid`, `username`, `name`, `avatar_url`) |
| `SendTextJSON(threadID, text, replyTo, otid, timeoutSeconds)` | Text send result JSON |
| `SendTextWithMentionsJSON(threadID, text, replyTo, otid, mentionsJSON, timeoutSeconds)` | Text send result JSON with optional person and `@everyone` mentions |
| `SendNewDMJSON(recipientFBID, text, otid, timeoutSeconds)` | New-DM send result JSON |
| `EditJSON(threadID, messageID, text, otid, timeoutSeconds)` | Edit result JSON |
| `UnsendJSON(threadID, messageID, timeoutSeconds)` | Unsend result JSON |
| `MuteJSON(threadID, muteSeconds, timeoutSeconds)` | Mute/unmute result JSON |
| `BlockUserJSON(igID, blocked, timeoutSeconds)` | Block/unblock result JSON |
| `PinJSON(threadID, pin, timeoutSeconds)` | Pin/unpin result JSON |
| `ChatThemesJSON(threadFBID, timeoutSeconds)` | Theme catalog and active theme data JSON for a conversation |
| `SetChatThemeJSON(threadIGID, themeID, timeoutSeconds)` | Set a conversation's chat theme |
| `ClearChatThemeJSON(threadIGID, timeoutSeconds)` | Return a conversation to the default chat theme |
| `DeleteThreadJSON(threadID, markAsSpam, timeoutSeconds)` | Delete thread result JSON |
| `AcceptMessageRequestJSON(threadID, timeoutSeconds)` | Accept message request result JSON |
| `AddMembersJSON(threadID, userIGIDsJSON, timeoutSeconds)` | Add one or more accounts (JSON array of IG user IDs) to a group |
| `RemoveMemberJSON(threadID, userIGID, timeoutSeconds)` | Remove one account (IG user ID) from a group; requires admin permissions |
| `LeaveGroupJSON(threadID, timeoutSeconds)` | Leave a group thread |
| `CreateGroupJSON(recipientFBIDsJSON, title, otid, timeoutSeconds)` | Create a group from a JSON array of 2–250 recipient FBIDs, with an optional title |
| `EditGroupTitleJSON(threadID, title, timeoutSeconds)` | Rename a group thread |
| `EditGroupAvatarJSON(threadID, avatar, timeoutSeconds)` | Set a group photo from `byte[]` |
| `RemoveGroupAvatarJSON(threadID, timeoutSeconds)` | Clear a group photo |
| `AddAdminsJSON(threadID, userIGIDsJSON, timeoutSeconds)` | Grant admin permissions to a JSON array of IG user IDs |
| `RemoveAdminsJSON(threadID, userIGIDsJSON, timeoutSeconds)` | Revoke admin permissions from a JSON array of IG user IDs |
| `SetTypingJSON(threadID, typing, timeoutSeconds)` | Typing signal result JSON; needs a running `StartWatch` on the same client |
| `RequestPresenceJSON(fbidsJSON, timeoutSeconds)` | Register FBIDs for presence updates; they arrive as `presence` watch events |
| `SetPresenceActiveJSON(active, timeoutSeconds)` | Start or stop the presence stream; `false` reports idle and closes the socket |
| `SendMediaJSON(threadID, filename, mimeType, data, replyTo, otid, timeoutSeconds)` | Upload/send in-memory bytes |
| `SendVoiceJSON(threadID, filename, mimeType, data, waveformJSON, replyTo, otid, timeoutSeconds)` | Upload/send in-memory audio as a voice note |
| `TranscribeAudioJSON(attachmentFBID, timeoutSeconds)` | Ask Instagram to transcribe one voice-note attachment; returns `{attachment_fbid, text}` |
| `ReactJSON(threadID, messageID, emoji, remove, timeoutSeconds)` | Reaction result JSON |
| `MarkReadJSON(threadID, messageID, longThreadID, timestampMS, timeoutSeconds)` | Read-receipt result JSON; the long ID and timestamp from a loaded thread avoid a re-query |
| `DownloadMediaJSON(threadID, messageID, part, destPath, timeoutSeconds)` | Download one attachment to `destPath` |
| `StartWatch(callback)` | Start the DGW watcher; `callback.OnEvent(eventJSON)` receives normalized events |
| `StopWatch()` | Cancel the watcher and wait briefly for the socket loop |
| `Close()` | Stop watching and release the client |

`ExportCookiesJSON` returns the values the upstream HTTP client updates from
`Set-Cookie` responses and refuses incomplete sessions, so a failed request cannot
overwrite a valid stored session. It is the only mobile method that returns cookies;
bootstrap tokens are never exposed. `x-ig-www-claim` is not a cookie and stays in
memory, where the next bootstrap re-derives it.

A `timeoutSeconds` value of zero or less uses 90 seconds. `SendMediaJSON` takes bytes
rather than a path so Android can pass the result of reading a content URI; the Go side
still enforces type and size limits. `SendVoiceJSON` is the audio-only voice-note
variant: `waveformJSON` is an optional JSON array of amplitudes (0..1) sampled at 9 Hz.
`DownloadMediaJSON` writes to a normal filesystem path, so Kotlin should pass a path
under the app cache directory. Errors are returned to Kotlin as exceptions.

Build the Android AAR from the repository root:

```bash
./scripts/build-android-aar.sh
```

The script finds the newest NDK under `$ANDROID_HOME/ndk`, checks that `gomobile` is on
`PATH`, ensures the module has the `gobind` tool directive, and writes
`app/libs/igcore.aar`. It strips Go debug info with `-trimpath -ldflags="-s -w"` and
builds all four ABIs by default; set `ABIS` to a comma-separated subset
(`armeabi-v7a`, `arm64-v8a`, `x86`, `x86_64`) to build only those, or `STRIP=0` to
keep Go symbols. `scripts/build-release.sh` wraps this with a per-ABI release build;
tagged releases rebuild it in `.github/workflows/release.yml` and sign the APKs.
The AAR is generated, not committed. It is consumed by
`app/build.gradle.kts`; the app manifest requests `INTERNET`, and the release keep rules
retain the gomobile classes.

The generated Java package is `com.goldrift.instadm.core.mobile`:

- `Mobile.new_(cookieJSON)` creates the client (`New` becomes `new_` because `new` is a
  Java keyword).
- `Mobile.version()` returns the pinned protocol version.
- `Client.mailboxJSON(limit, timeout)`, `mailboxPageJSON(cursor, limit, timeout)`,
  `threadJSON(...)`, `sendTextJSON(...)`,
  `sendMediaJSON(...)`, `sendNewDMJSON(...)`, `editJSON(...)`, `unsendJSON(...)`,
  `reactJSON(...)`, `markReadJSON(...)`, `muteJSON(...)`, `pinJSON(...)`,
  `deleteThreadJSON(...)`, `addMembersJSON(...)`, `removeMemberJSON(...)`,
  `leaveGroupJSON(...)`,
  `createGroupJSON(...)`, `editGroupTitleJSON(...)`, `editGroupAvatarJSON(...)`,
  `removeGroupAvatarJSON(...)`, `addAdminsJSON(...)`, `removeAdminsJSON(...)`,
  `setTypingJSON(...)`, and `downloadMediaJSON(...)` return JSON strings.
- `Client.startWatch(callback)` accepts a `WatchCallback` with
  `onEvent(String eventJSON)`; `stopWatch()` cancels it. The callback runs on a Go-owned
  thread, so Kotlin must keep it fast and must not call back into the same client.
- `int32` parameters become Java `int`; `[]byte` becomes `byte[]`; Go errors become
  exceptions.

The wrapper itself is covered by host tests. The Android tests live in
`app/src/androidTest` and require a cookie file under the app's external files
directory. `GoBindingSmokeTest` now also waits for a `connected` watch event.

## Validation status

- Build, cookie parsing, table rendering, thread normalization, read-receipt/seen
  derivation, error paths, watch backoff and permanent-error classification, typing
  event normalization, and the one-shot refresh after a 403 media response are covered
  by local tests.
- Typing is untested against a real account: both directions need the two extra sockets
  and a second account to watch.
- Group creation, rename, photo, and admin mutations are covered at the pure-helper
  seams (request JSON, validation, result normalization). They have not been exercised
  against a real account: creating a group, uploading a photo, and changing admins need
  a test group with two or more participant accounts. The `thread.name` and
  `thread.image` realtime cases use the pinned event structs but have not been observed
  on a live socket.
- `search` reached the real API and returned username, name, avatar, IG ID, and interop
  messaging FBID for each match, including accounts outside the viewer's contact list.
  Starting a conversation with one of those results (`send-new` to a recipient the
  viewer has never messaged) remains untested.
- Inbox pagination (`mailbox --after`) reached the real API and returned a well-formed
  empty page for a single-page inbox, but no account with more than one page was
  available, so a multi-page walk is unconfirmed. `--limit` caps the newest page only when
  Instagram returns a per-thread cursor, and otherwise keeps the whole page rather than
  skipping the threads it dropped.
- Real-account acceptance passed:
  - cookie login, inbox bootstrap, and mailbox query returned the viewer, `seq_id`, and
    a DM thread;
  - `thread` returned 20 messages with IDs, OTIDs, timestamps, and sender metadata, in
    oldest-to-newest order, with `has_more_older=true`;
  - `watch` connected to DGW and reported `connected` with a sequence ID;
  - `send` returned a canonical message ID, OTID, and timestamp, and the DGW echo
    arrived as `message.new` with matching message ID and OTID;
  - `mark-read` returned `validated=true` for the newest message;
  - `thread --json` returned `read_receipts` with the other participant's watermark,
    marked the viewer's own receipt `from_viewer`, and flagged the viewer's messages up
    to the other participant's watermark as `seen=true`;
  - `thread --after` returned the previous page's older messages, ordered
    oldest-to-newest, with the next cursor and no overlap;
  - `react` added and removed a reaction, and `watch` reported matching
    `reaction.add`/`reaction.remove` deltas;
  - `send-media` uploaded PNG, JPEG, and MP4 files and sent them; every returned message
    ID and OTID matched its `message.new` watch delta, which reported `kind=image` or
    `kind=video` with `media_count=1`;
  - `thread --json` exposed each attachment's FBID, CDN URLs, preview URL, and
    64×64 dimensions;
  - `media` listed and downloaded all three: the PNG decoded to identical pixels, the
    JPEG was 64×64 sRGB, and the MP4 was H.264 at 64×64 for 1 second. The CDN
    recompressed the image bytes, so file hashes are not stable;
  - `edit` changed a fresh text message within the edit window, and `watch` reported a
    matching `message.edit` delta;
  - `unsend` removed that message for everyone, `watch` reported a matching
    `message.delete` delta, and a later thread query no longer contained it;
  - `mute` and `pin` changed the mailbox `is_muted`/`is_pinned` flags on and off, and
    the mutation results matched the requested state;
  - `send-new` sent with a recipient FBID, matched its `message.new` watch delta, and
    resolved to the existing test thread; a truly new recipient remains untested;
  - a text send forced past its timeout left a pending outbox record; `outbox retry`
    reused its OTID, matched the `message.new` watch delta, and cleared the outbox;
  - the same forced-timeout and retry flow worked for a pending image send, including
    the stored absolute path and OTID match;
  - the `mobile` wrapper's real-account `MailboxJSON` and `ThreadJSON` calls returned
    valid JSON with the pinned protocol version.
- Test cookies live outside the repo at `~/.config/instadm/cookies.json` with mode
  `0600`.
- `fixtures/mailbox.redacted.json` and `fixtures/thread.redacted.json` are synthetic,
  redacted samples of the normalized shapes. Do not add unredacted captures under
  `fixtures/`; the `.gitignore` only tracks these two files.

## Development

```bash
cd go-core
go build ./...
go vet ./...
go test ./...
```

## License

InstaDM is licensed under the GNU Affero General Public License, version 3 or
later. See [`LICENSE`](../LICENSE) and
[`THIRD_PARTY_NOTICES.md`](../THIRD_PARTY_NOTICES.md).

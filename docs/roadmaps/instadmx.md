# InstaDMX roadmap 1.4

Baseline: GoldRift/InstaDM v1.15.0; exact upstream commit/tree are in `config/instadmx-assets/instadmx-upstream.json` and updated by the sync merge. This fork keeps the Kotlin and gomobile namespaces to minimize merge conflicts, but owns its application ID, update channel, signing key and data sandbox. AGPL attribution and original screenshots are retained.

| Batch | Milestones | Planned work |
| --- | --- | --- |
| A | M00–M01 | Fork identity, safe mirror and integration PRs, hosted CI, isolated signing and update pipeline, appearance settings foundation |
| B | M02–M03 | Limited-media state handling and authorized viewing, ordinary-media exports, media viewer and gallery |
| C | M04–M05 | AMOLED, color schemes, chat bubbles, wallpapers, spacing, typography and gestures |
| D | M06–M07 | Inbox layout and live visual profile editor |
| E | M08–M09 | Compatibility, regression, device and release acceptance |

## Synchronization operations

- Every six hours the fork workflow checks the upstream main branch and latest stable release. It pushes only a non-force fast-forward of the pristine upstream main mirror. A stable release that is already an ancestor of main is a no-op.
- A release integration takes place in a disposable worktree. The merge retains both parents and records the upstream source/tree. Conflicts abort and fail the Actions run. Existing candidate branches are adopted only if their exact trees and parents match. No force push or silent conflict resolution.
- The owner must enable Actions/scheduled runs on the fork and provision a dedicated `INSTADMX_SYNC_TOKEN` authorized for fork contents and pull requests, and to trigger PR CI. The token must not be placed in a checkout URL or logs. Strict main protection must require `InstaDMX required CI`; configure repository auto-merge if wanted. Without the required policy the PR is retained for manual review. A fork token may lack branch-protection read permissions; in that case the workflow refuses auto-merge.
- `InstaDMX CI` runs Go checks and Android tests/build in hosted CI, not on Termux. CI24 is not a defined workflow for this repository.
- Signed releases use only `instadmx-vMAJOR.MINOR.PATCH-x.REVISION` tags or explicit release dispatch. Configure the `instadmx-release` protected environment and independent `INSTADMX_KEYSTORE_BASE64`, `INSTADMX_KEYSTORE_PASSWORD`, `INSTADMX_KEY_ALIAS`, `INSTADMX_KEY_PASSWORD` secrets there. Release signing and device acceptance are independent of CI. The first release must be approved by the owner; do not reuse the upstream signing key. Source is preserved in this repository and its tagged history.
- Media with a sender-imposed view limit remains separate from ordinary media. No retention bypass or expired-media recovery is included in batch A.

## Settings foundation

The existing theme and dynamic color preferences are retained. The fork adds a local appearance-only profile export/import and reset in settings. It uses the Android document picker rather than direct external-storage writes. No account, cookie, notification or privacy preferences are exported or reset. Unsupported profile versions and malformed files are refused. Later theme/chat/inbox features will extend the versioned profile format.

Acceptance is tracked separately: local source checks, native apply/commit, hosted CI, physical-device validation and signed release. A planned or source-implemented row does not imply acceptance.

## Batch B1: media gallery and export

The conversation toolbar exposes a gallery of loaded server messages, including photo, video, reel, voice, file and limited-media categories. Older pages are loaded through the existing conversation pager. Up to 100 eligible attachments can be selected; export uses Android's document tree picker, SHA-256 filenames, exact-byte verification, duplicate detection, progress and cancellation. The fullscreen viewer adds save and external-player actions for eligible files. The existing viewer zoom, paging and playback controls remain in place.

Limited media remains explicitly marked; opening the notice hands off to the official Instagram inbox, not a claimed direct or permanent viewer. Restricted media is rejected before cache access and is excluded from export and sharing. No new Instagram endpoint, expired-media recovery or sender-restriction bypass is implemented. The pinned upstream protocol has no verified third-party temporary-media retrieval route. The filename prefix is configurable; SHA-256 suffixes and exact-byte verification remain mandatory. Playback looping can be toggled per regular video or reel. The settings screen offers 100, 250, 500 and 1024 MiB cache targets that apply on completed inbound and outbound transfers. Active temporary download files are not evicted.

Native required-CI tracking is registered using workflow ID 436079284 (InstaDMX CI). Branch protection and signing remain separately configured by the repository owner.

## Batch C: theme and conversation appearance

Device-local appearance now adds a dark-mode AMOLED option, custom opaque RGB accent and bubble colors, readable foreground selection, four transcript background presets, configurable cluster radius, chat message font scaling and density, and independent swipe-reply/double-tap reaction switches. Defaults preserve upstream rendering and gestures. The settings screen previews the same theme, color and spacing functions used by the transcript. V1 profiles remain readable; V2 profiles carry the new settings and refuse malformed or out-of-range input. Import/reset remains appearance-only and retains existing account, privacy and media preferences. The background presets do not import personal photo wallpapers; this remains separate from the planned visual editor. Android compilation and physical-device checks are separate acceptance gates.

## Batch D: inbox layout and visual appearance editor

Device-local inbox layout supports compact, standard and spacious rows, optional avatars, message previews, timestamps and a filter bar. Unread badges and typing indicators remain visible; the filter applies only to loaded conversations without altering their order or marking them read. Older pages can be requested explicitly while filtering. The visual editor stages a bounded appearance-only draft, offers chat/inbox previews under the draft theme, four presets and RGB swatches plus exact hex entry. Apply commits once; discard and external import/reset do not leak draft changes to saved settings. V3 exports include inbox settings while V1/V2 imports retain default inbox behavior. Android UI and physical device acceptance remain external.


## M08: compatibility and regression gates

Required CI checks the recorded upstream Git commit/tree and ancestry before installing SDKs. It retains the full Go build/vet/test and Android unit test gates, verifies the generated AAR before Gradle, and builds universal debug, release-like dev and offline demo APKs. The artifact gate checks exact four-ABI Go bridge inventories and ELF architecture, generated Mobile bindings, APK bridge bytes against the generated AAR, APK provenance, package IDs, SDK levels, signatures and the demo's missing INTERNET permission. Artifacts upload only after all checks pass; the debug artifact name and required CI context are unchanged. These are hosted builds, not local Gradle tasks or signed release acceptance.

Manual upstream synchronization dispatch defaults to a read-only compatibility rehearsal. It resolves the latest stable tag, creates the actual merge in a disposable worktree and reports its source/tree or refuses a conflict. It never publishes a branch, requests a merge or executes merged candidate code in the token-bearing workflow. Scheduled synchronization still uses the dedicated token and exact candidate recovery. A newly created synchronization PR is reconciled to its verified head before protected auto-merge can be requested. Read-only rehearsal success means mergeability only, not Android or Go compatibility.

Qualification covers original fork, export, appearance and inbox regressions plus malformed provenance, archive identity, ABI and offline demo controls. The current stable upstream v1.16.0 includes overlapping settings and background synchronization changes; the fork remains on recorded v1.15.0 until a real synchronization merge and fresh CI pass. Device testing, M02 restricted-media retrieval and M09 release qualification remain separate.

### M08-HF01: AAPT2 minimum-SDK badging compatibility

PR #5 run 46547811166 compiled and tested all three Android variants but refused the final APK gate at the minimum-SDK parser. Android AAPT2 renamed its badging field from `sdkVersion` to `minSdkVersion` (AOSP d228691c8c4e). Accept either exact field spelling, requiring a single numeric API 24 declaration; reject malformed, repeated, conflicting and incorrect fields. API 37 target, variant package identity, bridge bytes, signing, provenance and demo network isolation remain mandatory. Variant-specific SDK diagnostics include bounded observed field text. Regressions exercise both dialects before SDK setup, including the full three-variant verification route. The actual failed-run badging text was not retained; fresh hosted verification is required. No Android runtime or release acceptance is implied.

## M02 follow-up — limited-media authorization and policy integrity (staged audit)

The original M02 roadmap calls for limited-media state handling and authorized viewing. The pinned protocol still provides no verified third-party temporary-media retrieval or authoritative remaining-view count. The existing official Instagram inbox handoff is retained; no direct view-once/replay retrieval, expiry recovery, or sender-restriction bypass is introduced. `viewed` and `replayed` are policy labels, not a read/consumption event. Unknown policy is visibly distinct and never grants access. Explicit keep-in-chat media with an ordinary available attachment remains supported.

The Go core accepts only the pinned explicit keep-in-chat enum as ordinary Raven media. Unknown modes retain a redacted notice; both Go download target resolution and part selection refuse a nonempty policy even when the Boolean is absent or false. Kotlin rejects noncanonical JSON flag/mode types and treats any unrecognized nonempty policy as restricted. The same policy protects gallery, inline media, URL accessors, replies, viewer state restoration and exports. Historical/realtime cache reconciliation keeps original part indices, never copies cached content into restricted rows and retains observed restricted notices on missing/stale updates. Legacy database references are redacted on open; the exact existing schema is unchanged. Late file/waveform writes refuse restricted rows. Current stored ordinary policy is required before and after a download (including cache hits), and absent/pruned rows cannot authorize stale cache reuse. Restored viewer pages re-enter the guarded loader, the global viewer observes current thread restrictions, and export/share/external-player actions re-enter the loader. Unverified local files are not deleted by path; previously exported or already shared copies are not retroactively revoked.

Local standalone Kotlin tests exercise the actual policy, message model and cache reconciliation (Room annotations replaced only in the compile-only fixture); SQLite tests execute actual DAO statements and cleanup against the checked-in schema. Go/JVM integration, Android UI, Room KSP/callback behavior and official-app handoff on a physical device remain pending. The required Go 1.27.1 toolchain is unavailable locally (DNS download failure). Hosted and device qualification are separate.


## M03 follow-up — media reliability (staged audit)

The gallery retains its media filters, selection limit, verified exports, playback controls and restricted-media notices. It prunes stale selections, presents older-page retry, and opens eligible voice and generic files through the same current-row download gate and external chooser. Gallery, inline GIF/audio and viewer paths no longer trust stale server-media local paths. Current thread and nondeleted message identity are checked before using cached attachments.

Completed downloads use SHA-256 framed cache keys, private staging, exact byte-count validation and same-directory rename. Cache clearing invalidates in-flight inbound transfers; cancellation removes staging and allows retry. Concurrent requests for the same key share one transfer. Session changes refuse publication by the old client. Outbound cache copies verify bytes before publication and preserve the durable source on copy failure. Completed-file LRU excludes symlinks and staging, retains the newly published file, and is a soft target, not a hard disk quota or playback lease. Old sanitized inbound keys are not reused. Container-specific extensions are preserved; incompatible media MIME types are rejected.

Exports serialize within the app, request explicit truncation, verify the provider returned the requested name and identity, and verify exact content before accepting success. Duplicate content is retained without overwriting; incomplete or renamed new entries are rolled back. External player/share intents use read-only URI grants and ClipData.

Local checks: historical cumulative 63 Python regressions, 13 filesystem/export scenarios and five actual ProtocolRepository transfer scenarios with injected backend and typed JSON fixture. Android/Go bridge, Room KSP, Compose UI, real SAF providers, playback/chooser behavior and hosted JVM tests remain pending. Process-killed staging files can remain in OS-managed cache; cache eviction is not a hard quota or active-player pin. No restricted-media retrieval capability or release is introduced.

# InstaDMX roadmap 1.0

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

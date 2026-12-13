# M16 baseline extraction (M17 P01–P02)

The ordered patch series records the exact shared-file delta from the pinned InstaDM v1.18.0 tree to the accepted M16-HF01 InstaDMX tree. Fork-only additions remain at their existing canonical paths; `inventory.json` accounts for every changed path, including binary deletions and file mode changes. `series.json` lists patch order, integrity digests, and the independently verified intermediate trees.

Patches apply independently at the file level but feature behavior is coupled. In particular, shared settings and message/chat hosts contain wiring for multiple features. Do not treat a patch as a removable feature without subsequent semantic dependency review and tests. No new source reconstruction, automatic upstream replay, CI gate, release, or runtime behavior is activated by this extraction. Existing main remains buildable and is still the source of production builds. Do not edit the extracted baseline to represent a future upstream version without a reviewed migration.

The reference tree predates this metadata directory: reconstruction equivalence refers to the M16-HF01 application tree, not the tree containing the extraction metadata. All executable and protected changes require the existing review boundary.

## P03: ordinary retained-source projection

The 122 retained files remain in the existing application, resource, test,
workflow, documentation and tooling locations, not a duplicate `fork/` tree.
`retained-source.json` binds their exact checked-out bytes and Git modes to the
historical P01/P02 inventory. Run `python3 -B scripts/instadmx_retained_source.py`
from the fork to verify the actual files and project them into a temporary Git
object store and index. No source checkout, original index, refs, or build
workflow is modified. Missing, changed, nonregular, symlinked, overlapping or
incorrectly-modeled retained paths refuse the projection. The reviewed roadmap
is the single migration-document difference: the live projection reports it
and a separate historical witness restores only its original blob. P03 does
not replay upstream patches, authorize feature removal, activate CI or change
stable provenance. General reconstruction and update authority remain P04+.

## P04/P05: locked offline replay

`upstream.lock.json` is reviewed authority for this M16 extraction. It binds the
upstream and historical fork repository, commit and tree, every metadata file,
ordered patch digest and size, and both expected projection trees. The verifier
pins the lock digest in reviewed source; changing a lock or any of its inputs
requires a reviewed source change, not an automatic repin.

Run `python3 -B scripts/instadmx_reconstruct.py` from this repository to replay
all eleven patches from the pinned upstream commit in a disposable bare Git
repository. Every intermediate tree is checked before and after application.
The importer consumes captured metadata and verified ordinary source bytes.
It verifies both the live and historical trees without executing application,
Git hook, build, workflow or patch contents. At P05 the historical tree differed from
the live projection only in the reviewed roadmap. P09 adds the CI control delta below. The extraction metadata and
migration tool itself are not part of either reconstructed application tree.

For an optional deterministic uncompressed source tar, supply `--output` with
an absent absolute path outside the source checkout and its Git directory.
`--historical` exports the exact accepted M16 tree instead of the live
projection; both are always verified. The archive is published only after
successful verification using exclusive publication on the output filesystem:
a hard link where supported, or libc renameat2 with RENAME_NOREPLACE on
Android/Linux. Unsupported filesystems refuse rather than overwrite or partially
publish. Extract the archive into a new empty directory for offline inspection
or a separately authorized build. No automatic fetch, sync, build, install,
workflow activation, signing, or remote operation is performed. P06 onward
remain responsible for broader format support, dependency/ownership policy,
production CI activation and interrupted-operation qualification.

## P06/P07: exact entry transitions and complete-stack policy

The v2 lock also pins `patch-policy.json`. Its reviewed linear dependencies
require the entire ordered stack, not a minimum semantic feature graph. No
optional/partial patch selection is supported. The retained-source importer is
eligible only after the final patch is verified. Each patch's actual raw Git
delta must equal the inventory's exact path, addition/modification/deletion,
blob and mode transitions, in addition to the existing pre/post tree checks.
Binary additions, replacements and removals use Git binary patch semantics;
mode-only executable transitions preserve blob identity. Regular Git blob modes
100644 and 100755 are supported; symlinks, gitlinks and other unsupported entry
types fail closed. Explicit deletion means absence in the output tree, not an
empty placeholder. Tests exercise synthetic binary and mode-only cases and the
real M16 patch inventory. No production CI or upstream update is activated.

## P08/P09: strict checkout drift gate and required CI

Run `python3 -B scripts/instadmx_reconstruct.py --verify-checkout` in a clean
committed checkout before building. The gate compares the reconstructed live
projection to HEAD and the actual index, including all unchanged upstream
files, and reads every tracked file to verify its Git blob and executable
mode. Only the exact named migration tooling and metadata roster is outside
the replayed tree; its checked-out bytes must match HEAD and the index.
Unknown paths, including ignored build outputs, are refused. Use a fresh
checkout for CI or local qualification; the command never cleans files.
The v3 lock records the reviewed CI workflow change as a control-plane delta
separate from the roadmap delta. Historical reconstruction still restores
only those two original blobs. Required CI binds this check to GITHUB_SHA
before tests, toolchain setup and builds, retaining the success receipt even
if a later gate fails. No upstream sync, release or signing authority changes.
The verifier itself is reviewed source, not an independent trust root;
changes to the verifier and pins require normal protected review.

## P10/P11: preserved history and independent equivalence

The required CI invocation now includes `--verify-equivalence` with
`--verify-checkout --expected-commit`. The accepted M16 commit and its pristine
upstream ancestor must remain reachable through the complete real parent
graph. Shallow, partial, grafted, replaced or unrelated histories refuse; no
automatic fetch, reset, rebase, cleanup or mutation is performed. Native
delivery remains the existing source-bound Devtool lifecycle against the
published base, with independent fixture and owner-host acceptance.

The receipt also binds per-path Git mode and blob identities and independent
SHA-256 byte fingerprints for the full historical and live projections. Only
the reviewed roadmap and required CI control change distinguished them at P11. The
regressions audit a real historical archive member-by-member against original
Git objects, including a changed-byte refusal, without extracting it. This
is source equivalence, not Android runtime, device or release acceptance.

## M17-HF01: close release-gate and archive-verification gaps

The signed-release workflow now requires the same exact-SHA checkout and
history-equivalence verification before build setup or signing, and retains its
success receipt even if a later step fails. Its reviewed control-plane delta is
pinned along with the required CI and roadmap. The stable sync and experimental
upstream-main rehearsal remain unchanged; a newer upstream baseline requires
reviewed M18 migration, not a silent repin.

Independent archive verification now also requires canonical ordered tar bytes,
including the exact end markers and padding, using one open regular-file
snapshot. Trailing data, alternate representations, and changed archive bytes
fail closed. With `--verify-equivalence --output`, independent archive
verification is required before the final archive is published. The historical
patch bytes and intermediate trees remain unchanged; the separate pinned
post-replay release control is restored for the historical witness. The ancestry proof also enumerates reachable objects and refuses missing
older trees/blobs even if the final tree and parent commits are intact. No
release signing or external acceptance is implied by these local checks.

## P12: interruption and publication recovery

SIGINT, SIGTERM and SIGHUP cancel the CLI, unwind the isolated replay and
archive scratch state, and return the corresponding nonzero signal exit.
The source checkout, index and refs are never rewritten. The archive is
fully written and synced before exclusive publication; the parent
directory is synced before a success receipt. An existing output is never
overwritten, even if another writer creates it during reconstruction.

After an uncertain exit, inspect the requested output. If it is absent, a
new verified reconstruction is safe; never infer successful publication
from a process exit or scratch file. If the output exists, run the same
locked command with `--reconcile-output` instead of `--output` and require
`--verify-checkout --verify-equivalence` and the original `--expected-commit`
when one was supplied. Add `--historical` for a historical archive. This
read-only route replays and checks the exact source, verifies the complete
canonical archive and reports `VERIFIED_EXISTING` without replacing it.
An invalid archive or wrong source refuses; do not delete or replace it
automatically. A directory-sync error may leave a complete published file;
reconciliation verifies its current contents, not historical durability.

SIGKILL or power loss cannot guarantee cleanup or a final receipt. Private
scratch under TMPDIR and hidden export staging files may remain after such
a stop. They are not authoritative and are never adopted or removed by a
subsequent invocation. Preserve them until the original process is confirmed
dead and the operator has reviewed the output and scratch ownership. The
export requires an exclusive publication primitive. Android Python may omit
`os.link`; the libc `renameat2(RENAME_NOREPLACE)` fallback preserves atomic
no-overwrite behavior, without a check-then-rename race. Unsupported publication
refuses without overwriting. Actual Android/device
and hosted acceptance remain separate.

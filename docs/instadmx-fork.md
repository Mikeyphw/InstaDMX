# InstaDMX source ownership

The Android module keeps the upstream `com.goldrift.instadm` namespace for application wiring, protocol, Room schema, shared message models and rendering. Go and generated gomobile namespaces remain unchanged. Fork implementation lives in `app/src/main/java/io/github/mikeyphw/instadmx/`:

| Directory | Responsibility |
| --- | --- |
| `appearance/` | Profile codec and draft, inbox presentation, color and geometry policy, Compose visual editor and rendering extensions |
| `media/` | Restricted attachment policy and cache reconciliation, ordinary media cache and verified export, gallery and picker UI |
| `settings/` | Fork settings items and actions, bounded profile document input |
| `updater/` | Independent update asset contract, transport validation and verified stream transfer |

Fork-exclusive JVM and instrumented tests use matching namespaces under `app/src/test/java` and `app/src/androidTest/java`. Shared upstream test files still exercise shared models and integration routes. Fork string resources live in `app/src/main/res/values/instadmx_strings.xml`; resource names and generated `R` namespace are unchanged. The hosted compatibility verifier requires the relocated JVM report names and rejects missing or unsuccessful suites.

The upstream Settings screen delegates the customization items and cache limit control to `ForkSettings`. The screen owns the general navigation, theme mode, notifications and background sync controls. The profile document launchers remain registered at the screen composition, not inside a lazily disposed list item. Existing row keys, callbacks, profile formats, preference keys, theme defaults, cache limits and release channel are preserved. This is a source isolation refactor, not a new screen design or a data migration.

Do not duplicate these implementations into upstream paths to resolve a merge conflict. Review a new upstream file at an old fork-owned path as a separate upstream change. Explicitly integrate any overlapping behavior and update callers, tests and the ownership record. Shared integration points remain subject to semantic review; this refactor does not authorize automatic conflict resolution. M12 will address more stable integration contracts, and M13 will add synchronization policy.

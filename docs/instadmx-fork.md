# InstaDMX source ownership

The Android module keeps the upstream `com.goldrift.instadm` namespace for application wiring, protocol, Room schema, shared message models and rendering. Go and generated gomobile namespaces remain unchanged. Fork implementation lives in `app/src/main/java/io/github/mikeyphw/instadmx/`:

| Directory | Responsibility |
| --- | --- |
| `appearance/` | Profile codec and draft, inbox presentation, color and geometry policy, Compose visual editor and rendering extensions |
| `media/` | Restricted attachment policy and cache reconciliation, ordinary media cache and verified export, gallery and picker UI |
| `integration/` | Versioned settings port, revision-bound snapshot, persisted fork field codec |
| `settings/` | Fork settings items and actions, bounded profile document input |
| `updater/` | Independent update asset contract, transport validation and verified stream transfer |

Fork-exclusive JVM and instrumented tests use matching namespaces under `app/src/test/java` and `app/src/androidTest/java`. Shared upstream test files still exercise shared models and integration routes. Fork string resources live in `app/src/main/res/values/instadmx_strings.xml`; resource names and generated `R` namespace are unchanged. The hosted compatibility verifier requires the relocated JVM report names and rejects missing or unsuccessful suites.

The upstream Settings screen delegates the customization items and cache limit control to `ForkSettings`. The screen owns the general navigation, theme mode, notifications and background sync controls. The profile document launchers remain registered at the screen composition, not inside a lazily disposed list item. Existing row keys, callbacks, profile formats, preference keys, theme defaults, cache limits and release channel are preserved. This is a source isolation refactor, not a new screen design or a data migration.

Do not duplicate these implementations into upstream paths to resolve a merge conflict. Review a new upstream file at an old fork-owned path as a separate upstream change. Explicitly integrate any overlapping behavior and update callers, tests and the ownership record. Shared integration points remain subject to semantic review; this refactor does not authorize automatic conflict resolution. M13 will add synchronization policy.

## M12: integration contract v1

The upstream screen accepts `ForkSettingsPort`, rather than appearance, draft and cache-specific callbacks. The production implementation is `SettingsStore`; its single snapshot includes the complete portable appearance, revision and media cache limit. Mutations are synchronous on the main thread, and a successful draft apply uses the same revision-checked path as before. A fork-owned `rememberForkSettingsPresentation` registers document and dialog launchers outside lazy rows and binds the three mutations. The host screen supplies this presentation to its two insertion points. Future fork settings controls can change inside that implementation without adding upstream screen parameters.

`ForkPreferenceCodec` owns `chat_appearance`, `appearance_revision` and `media_cache_limit_mib`. `ForkPreferences` reads them independently, falls back per field on malformed or missing values, and writes via the existing host editor. This intentionally retains `instadm.settings`, the three existing keys, portable V1/V2/V3 profile formats and all existing upstream keys. No data migration, reset or second preferences store is needed. Theme mode and dynamic color continue to load from their upstream keys; the profile copies support import/export only. Applying a profile intentionally updates those theme fields, while privacy, sync, playback and cache settings remain independent. The host commits upstream and fork fields together in one editor transaction.

The port is the stable settings integration boundary, not a promise that every shared Android type or protocol API has been decoupled. Shared media/rendering/model contracts remain unchanged. Upstream synchronization must preserve this boundary and run its exact regression suite before accepting a merge.

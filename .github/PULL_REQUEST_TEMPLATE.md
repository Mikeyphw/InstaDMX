## What changed

<!-- One or two sentences. What behavior is different for a user or caller? -->

## Why

<!-- The bug or need behind it. Link the issue if there is one: Closes #123 -->

## Checks

<!-- Run what matches your edits. Delete lines that do not apply. -->

- [ ] `go build ./... && go vet ./... && go test ./...` (from `go-core/`)
- [ ] `./gradlew :app:testDebugUnitTest`
- [ ] `./gradlew :app:assembleDebug` (UI or Go binding changed)
- [ ] `./scripts/build-android-aar.sh` (Go under `igcore/` or `mobile/` changed)
- [ ] `./gradlew :app:connectedDebugAndroidTest` (device only; say so if unrun)

## Tests

<!-- Name the seam and the test that fails without this change. If it has no
test, explain why. "Existing tests cover it" needs the test name. -->

## Demo and screenshots

- [ ] Visible UI change has matching updates in `app/src/demo/.../DemoData.kt` and `DemoProtocol.kt`
- [ ] `screenshots/` left alone (it is refreshed only in the release commit)
- [ ] Not applicable

## Notes

<!-- Migrations, protocol quirks, follow-up work, anything you could not verify. -->

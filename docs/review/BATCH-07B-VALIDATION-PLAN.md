# Batch 07B validation plan and results

## Cloud source compilation and regression

Command:

    JAVA_HOME=/workspace/.ywidget-tools/jdk-17 GRADLE_USER_HOME=/workspace/.ywidget-tools/gradle-home ./tools/compile-batch04-android-sources.sh

Final run exit 0: 11 core Kotlin sources + 20 Android-dependent product sources compiled, 33 test classes / 309 tests passed. The script uses cached Android API 35 dependencies and compiler plugins. It is not a Gradle task or APK build. The final source scanner included newly added product/test files.

Final whitespace checks: git diff --check and git diff --cached --check passed before report-only edits; rerun once before registration.

## Focused behavior covered

- Generation-owned news and rain markers: generation replacement clears old markers; stale worker save/clear cannot remove a newer owner's marker.
- Manual intent queue: bounded persistence/coalescing, claim/release/reclaim after simulated process restart, incarnation/revision and live-ID validation, durable rain-dispatch acknowledgment.
- Weather/rain: exact coordinate key separation, same-location fetch coalescing, different-location independent fetches, per-owner revision projection, retry state separation, cache schema/size rejection, TTL/expiry behavior, and common-state compatibility.
- Integrated fake pipeline: persisted manual request -> claim -> production shared Weather/Rain coordinators with fake fetch -> DataStore save -> widget-scoped projection -> release/reclaim -> acknowledgment. The actual Yahoo/Open-Meteo clients were not invoked.
- Settings/profile behavior: new personalization snapshots current common weather/rain/interval values; existing schema1 and null overrides remain readable as common inheritance. Existing WorkManager policy tests remain in the suite.
- Independent review found two issues (unscoped duplicate rain enqueue for manual refresh and interval control disabled by an unrelated blank fixed-location input). Both were fixed and re-reviewed; no new P1/P2 was reported.

## Not run

- Gradle tasks, Lint, APK/package signing, real WorkManager scheduler, Glance rendering, device/emulator, Geocoder behavior, live Yahoo/Open-Meteo HTTP, and account quota verification.
- GitHub Actions were not started. No PR was created.

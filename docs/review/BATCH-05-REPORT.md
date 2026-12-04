# Batch 05 — UI/UX and refresh regression report

Date: 2026-12-04 (Asia/Tokyo)

## Scope, sources, and baseline

- Instruction source: `review/instructions:docs/review/BATCH-05.md`, blob `2d913f3a19dd6dc722cea4b07159606f71ef7fc3`, fetched again before finalization. The instructions branch is read-only for this task.
- Common policy documents BATCH-00, BATCH-00A, BATCH-01 §1A, and BATCH-02 through BATCH-04 were followed.
- Product baseline: `renewal/develop` commit `6e775ede077d3f38b0b3f92d60209cb83db6e523`, tree `ee96eaceb616f220045cf2b3b7617036b59bac64`. Work was done in an isolated copy; the pre-existing dirty `/workspace/YWidgetForAndroid` checkout was left untouched.
- The standard 4x2 widget, 250x110dp minimum, horizontal/vertical resizing, current basic hierarchy, settings defaults, application ID, provider metadata, and signing configuration were preserved. No Gradle dependency/version, permission, manifest, or provider metadata change was made.
- No PR was created and no GitHub Actions workflow was invoked.

## A — Batch 04 review regressions

| Finding | Investigation and correction | Regression coverage |
|---|---|---|
| R-022 P2 — old cache consumes the 200-item / 5MiB bound and hides newly fetched news | `WidgetPreferences.saveNews` now replaces cache on full selected-category success; on partial results it replaces successful categories, retains unaffected and failed-category content, deduplicates URLs, prioritizes incoming successful items before applying the existing safety limits, and orders retained results by `NewsCategory` order. Categoryless legacy items are discarded after full success and retained where partial success needs cached fallback. The limits and persisted format remain unchanged. | DataStore tests cover full replacement of legacy cache, partial category preservation, category ordering, URL deduplication, all-successful new items surviving 200 items/5MiB bounds, and retained cache behavior. |
| R-023 P2 — manual refresh retries successful services/categories | Initial manual attempt still fetches the full requested selection. Subsequent WorkManager attempts plan only pending retry categories/weather. Retry codec v2 records the retry set and unresolved news failures; v1 remains readable. A successful retry clears only the categories it resolves, and another unresolved service keeps the overall result partial/failed. Retry remains within the existing maximum attempt/backoff policy. | Retry planning, v1/v2 codec compatibility, and per-category unresolved/success transitions are covered in `RefreshPolicyTest`. |
| R-024 P2 — queued marker left on no-op or valid retry misclassified as orphan | A no-request worker clears only the queued marker for its expected generation and returns without changing the last result. Active queued work remains protected; orphan detection also expires implausibly future timestamps after the grace window (including clock reversal) without affecting a newer generation. | Refresh policy tests cover no-op state preservation, queued/retry state, generation ownership, and timestamp reversal/future behavior. |
| R-025 P3 — incorrect result message when both services fail | Result text selection is centralized in a pure helper and chooses messages from requested/prior-unresolved service state and success/failure counts. A retry success cannot erase an unrelated unresolved error. | Refresh policy tests cover both/news/weather-only failures, partial and full success combinations. |

Independent review by the existing Batch 04 review agent found five concrete issues during this work: shortcut save feedback inverted; transient category errors not resolved after retry; category order reversed; a single remaining category appeared toggleable; and grapheme truncation needed broader Unicode handling. These were corrected and relevant tests added. The reviewer then confirmed those findings resolved and reported no additional actionable issue. Reviewer model/settings were not surfaced by the environment.

## B — Widget UI/UX

Kept the header, divider, optional fresh-only rain banner, weighted scrollable news list, and footer in the existing order. Header prioritizes title/category, concise weather state, and the refresh affordance; category labels truncate safely. Weather distinguishes disabled, unconfigured, loading, permission denial, stale value, and failure. The footer communicates refresh state in text, retains the date/“何の日” action, and shortens long launcher labels according to 1–3 configured slots. The existing news count preference (3–8) remains unchanged. The refresh affordance remains 32dp to avoid taking disproportionate space from the compact 4x2 news region.

Rain remains visible only when enabled and fresh; thresholds and alert semantics were not changed. Alert foreground selection uses white on red/deep-orange and dark text on orange/amber. The actual color pairs are checked by a contrast-ratio test at 4.5:1 or higher. Widget/category/launcher strings are grapheme-safe, including combining marks, emoji, flags, Hangul, and Indic sequences.

See `BATCH-05-UI-DESIGN.md` for the source hierarchy, prioritization, settings sections, accessibility limits, and distinction between source-based review and rendered-device confirmation.

## C — Settings structure and operation outcomes

Settings flow now distinguishes Loading/Loaded/Failed and does not present a writable default while persisted state is unresolved. Fixed location input is saveable across recreation and protected from unrelated preference emissions until explicit save. Permission is checked again on activity resume. Category/radio rows expose semantics and at least 48dp height; the last selected category is disabled from toggling. Fixed-location save, shortcut slot rejection, refresh enqueue failure, no widgets, and queued/offline outcomes receive explicit status feedback. PackageManager queries run on IO and app options refresh with lifecycle resume.

Existing news/weather/rain/launcher/update choices and defaults are retained. Help text now describes Yahoo rain opt-in/coordinate sharing, approximate 15-minute checks, WorkManager's non-guaranteed timing, the 15-minute periodic minimum behind the stored 10-minute option, and reset behavior that preserves configuration/cache.

## D — Display state, accessibility, and compatibility

Display/status decisions are factored into testable production helpers used by the widget. Existing URL, Yahoo fallback, today, launcher, and manual refresh actions remain. No new permission, dependency, or public API beyond the project's existing API 26–35 range was introduced. Settings targets and widget-space limitations are documented. Real host rendering, widget hit bounds, focus order, TalkBack, and enlarged-text behavior are not established by source/JVM compilation and remain device checks.

## E — Verification and artifacts

Executed from the isolated worktree:

```text
JAVA_HOME=/workspace/.ywidget-tools/jdk-17 \\
GRADLE_USER_HOME=/workspace/.ywidget-tools/gradle-home \\
ANDROID_JAR=/workspace/.ywidget-tools/android-sdk/platforms/android-35/android.jar \\
tools/compile-batch04-android-sources.sh
```

Result: **Compiled 11 core and 13 Android-dependent product Kotlin sources; ran 27 test classes against Android API 35/cached artifacts. JUnit: OK (266 tests).** Existing 250-test baseline plus 16 newly added test cases passed. `git diff --check` also passed before registration.

The cache-manifest generator now emits `tools/batch05-artifact-version-differences.txt`. It records 8 requested version substitutions and 32 missing binary coordinates. The existing cached artifact manifest was not changed and product dependencies were not altered. This compile uses the available cached artifacts and Android 35 stub; it is not a Gradle-resolved dependency graph verification.

Not run: full Gradle test/build, Lint, APK generation, signing, Android provider integration, emulator/physical device, Glance rendered preview, TalkBack, real launcher resize, network/API access, or power behavior. No `adb` or Android device was available. The previously observed Gradle local-socket restriction had no new evidence of change, so Gradle was not retried. BuildConfig placeholder and source compile do not validate credentials or a release build. No fabricated screenshot was created.

## F — Self-review, registration, and remaining limits

Final source review checks retry generation ownership, no-op marker cleanup, persisted v1 compatibility, selected-category cache replacement/retention, 200-item and 5MiB bounds, selected category ordering, long/unicode labels, initial settings load state, operation feedback, and unchanged widget metadata. No existing report, manifest, build configuration, signing file, or instruction branch was edited. No user checkout changes were included.

The UI source/design can be reviewed now, but actual device/launcher visuals and interactions still need Batch 06 verification. This batch makes no claim that those unrun checks passed.



Model constraint: the user requested GPT-6 Luna as the default. This execution surface does not expose a control or telemetry confirming the actual main model or reasoning effort, so usage cannot be asserted. No above-cap model was requested or intentionally called. Independent reviewer model/settings are likewise not exposed; token and usage totals are unavailable.


## Registration record

- Commit: `648590bdaedb45f89bc2dbd4fc8d87f23dac4001`, parent `6e775ede077d3f38b0b3f92d60209cb83db6e523`, tree `5dd6ead6ffdad660945e1c52c4870394e9a8dc85`.
- `renewal/develop` was updated from the expected SHA with a non-force ref update and then read back at the new commit. Its parent and tree match the values above.
- The commit contains six production Kotlin files, five test files, the cache-manifest generator, this report, `BATCH-05-UI-DESIGN.md`, and `batch05-artifact-version-differences.txt`. The post-registration recursive tree confirms the existing BATCH-00 through BATCH-04 reports and provider metadata remain present/unchanged.
- Post-registration Actions push-event query returned zero runs. The recursive tree has no `.github/workflows` paths. No workflow was started by this task.
- ChatGPT review is pending. No PR was created.

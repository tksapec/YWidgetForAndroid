# Batch 04 Completion Report

## Scope and starting point

- Product base: `renewal/develop` `e1beb3504ebca732282bf5da6f62b669d9d76237` (tree `43ca1d3ce9549770d68fed7977a613dfd80c2492`).
- Instruction source: `review/instructions` commit `74e15543d28187bb32cc4ef96da0ed6f3e9120ba`; read BATCH-00, BATCH-00A and BATCH-01 through BATCH-04. The instruction branch was read only.
- Worktree was isolated from the existing checkout and began with a byte-for-byte tree match to the product base. No workflow files were present in the base tree.
- No Gradle build, GitHub Actions run, PR, or UI redesign was started. Android source verification used the existing JDK 17, Android API 35 stub and cached artifacts; the compiler's `BuildConfig` used an empty placeholder and did not include signing material or a client credential.

## Findings and changes

| Item | Result |
| --- | --- |
| R-018 | Refresh planning now distinguishes news categories from weather, persists retry targets with a versioned codec, retries only transiently failed selected categories/services for at most three attempts, and preserves previous completion data at enqueue. News cache entries carry an optional source category so retry writes replace only successfully fetched categories and preserve other cached categories. No-op due-only work leaves result timestamps untouched; category-less legacy entries remain readable. |
| R-019 | News JSON writes are filtered and bounded by escaped UTF-8 bytes and item/field limits; invalid or oversized incoming data cannot replace a valid cache. Oversized cache and launcher JSON are rejected before parsing and launcher writes reject overlong/control-character values without replacing prior valid slots. Cache freshness is invalidated when the decoded news/weather values are unusable. Invalid active rain-alert fields are discarded as a unit. Settings and persisted error projections sanitize invalid values while preserving existing DataStore names and types. |
| R-020 | Widget disable broadcasts no longer directly cancel shared work. A serialized setup worker checks the installed widget count, awaits teardown cancellation only when none remain, and reconciles work after a widget is re-added. Generation-guarded state writes protect newer widget work from stale completion. |
| R-021 | Queued state includes a timestamp and is reconciled against WorkManager's ENQUEUED, BLOCKED, and RUNNING states. Missing enqueue state is cleared only after a grace period; real offline/backoff work stays queued. Enqueue failure clears the marker without replacing previous completion data. |
| A | Network retry classification is shared and based on typed HTTP/transport errors; it keeps 408, 429, and 5xx retryable and format/empty responses non-retryable. Article URL duplicate handling remains URL-based. Rain polling uses the shared typed policy. |
| B | Time, generation, cache, retry and work decisions remain behind pure policy/helpers and existing DataStore/work boundaries; no dependency injection framework was introduced. |
| C | Existing key names/types/defaults were inventoried below. UI interval choices (10/15/30/60 minutes), display-count bounds (3–8), and same-value location updates are aligned with persisted settings behavior. Future per-widget scope is documented separately; it is not implemented here. |
| D | Diagnostic summaries emit error presence rather than stored messages; persisted provider errors are normalized to fixed messages on read/write. Raw exception messages, URLs, response bodies, coordinates and client credentials are not added to logs. |
| E | Added a deterministic cached-artifact manifest generator using direct project dependencies plus cached Gradle module/POM metadata, and API 35 JVM verification scripts. The generator follows Android variant metadata and freezes one available binary per coordinate; the compile script no longer scans unrelated artifacts or multiple versions at execution time. |
| F | This report records the baseline, deltas, compatibility constraints, verification and environment limitations. Prior review reports remain unchanged. |

## DataStore contract inventory

Store name remains `widget_settings`. Types below are Preferences DataStore types; absent keys use the code defaults. Existing keys are not renamed, deleted, or migrated. The two Batch 04 additions are called out.

| Key | Type | Default / interpretation |
| --- | --- | --- |
| `category` | String | `Top`; legacy fallback for category selection |
| `selected_categories` | String | Absent: use `category`; unknown names are ignored and empty selection falls back to `Top` |
| `display_count` | Int | `4`, clamped to 3–8 |
| `display_style` | String | `Standard`; unknown names fall back to `Standard` |
| `update_interval_minutes` | Long | `60`; reads/writes normalize to the nearest supported UI choice: 10/15/30/60 |
| `news_json` | String | Empty; bounded JSON list, malformed/invalid values project as empty |
| `news_updated_at_millis` | Long | `0`; only fresh when a valid nonempty news cache is decoded |
| `news_refreshing` | Boolean | `false` |
| `refresh_queued` | Boolean | `false` |
| `refresh_queued_at_millis` | Long | `0`; **Batch 04 addition**, enqueue/retry marker timestamp |
| `refresh_started_at_millis` | Long | `0` |
| `refresh_generation` | Long | `0`; generation guard for refresh writes |
| `refresh_retry_targets` | String | Absent/empty; **Batch 04 addition**, `v1|<category names>|<weather bit>` |
| `weather_enabled` | Boolean | `false` |
| `weather_location_mode` | String | `Disabled`; unknown names fall back to `Disabled` |
| `location_label` | String | Absent |
| `fixed_location_query` | String | Empty |
| `fixed_latitude` | Double | Absent; must be finite and within ±90 |
| `fixed_longitude` | Double | Absent; must be finite and within ±180 |
| `weather_code` | Int | Absent |
| `temperature_celsius` | Double | Absent; must be finite |
| `weather_updated_at_millis` | Long | `0`; invalid enabled-location cache loses freshness |
| `weather_refreshing` | Boolean | `false` |
| `rain_alert_enabled` | Boolean | `false` |
| `rain_alert_generation` | Long | `0`; location/enable write guard |
| `rain_alert_level` | String | Absent => `None`; unknown names fall back to `None` |
| `rain_alert_minutes_until_rain` | Int | Absent |
| `rain_alert_rain_at_millis` | Long | Absent |
| `rain_alert_rainfall_mm_per_hour` | Double | Absent; finite nonnegative value required for an active alert |
| `rain_alert_nearby_only` | Boolean | `false` |
| `rain_alert_updated_at_millis` | Long | `0`; invalid active alert loses freshness |
| `last_rain_alert_error` | String | Absent; normalized to a fixed safe diagnostic category |
| `last_news_error` | String | Absent; fixed partial/failure category only |
| `last_weather_error` | String | Absent; fixed safe weather category only |
| `last_refresh_started_at_millis` | Long | `0` |
| `last_refresh_finished_at_millis` | Long | `0`; retained until real work starts/completes |
| `last_refresh_result` | String | Absent; unknown result falls back to null |
| `last_refresh_message` | String | Absent; current writers use fixed product messages |
| `last_widget_updated_at_millis` | Long | `0` |
| `last_widget_update_error` | String | Absent; normalized to a fixed diagnostic category |
| `last_current_latitude` | Double | Absent; must be finite and within ±90 |
| `last_current_longitude` | Double | Absent; must be finite and within ±180 |
| `last_current_location_label` | String | Absent |
| `last_current_location_at_millis` | Long | `0`; current location cache expires after 30 minutes |
| `launcher_app_slots_json` | String | Absent; bounded JSON, invalid values map to three empty slots |
| `launcher_apps_json` | String | Absent legacy launcher format; bounded before parse |

## Verification

- Baseline: all 23 product Kotlin source files compiled against API 35; 26 JUnit classes / 227 tests passed with `tools/compile-batch03-android-sources.sh`.
- Batch 04 regressions cover actual DataStore serialization, category-specific retry preservation, queued-state recovery, generation guards, weather-only retry flags, cache size/invalid values, error redaction and typed network failure classification.
- Post-change: final run of `tools/compile-batch04-android-sources.sh` compiled all 24 product Kotlin sources (11 core and 13 Android-dependent) and passed 250 tests in 27 classes against Android API 35 using the pinned cached artifact manifest.
- `git diff --check` is run before registration. Gradle remains unavailable in the unchanged environment due the previously observed localhost socket restriction; no repeated Gradle attempt was made.
- All legacy DataStore keys remain readable; JSON's new nullable `sourceCategoryName` field defaults to null for older cached items. The current 4×2 widget and 250×110 dp bounds were not changed.

## Self-review and remaining limits

- Retry writes preserve category order for the current enum ordering and update only successful categories; older category-less items remain readable and cannot be attributed to a category until refreshed.
- The artifact manifest was built from cached Gradle module/POM metadata; for a referenced variant whose requested binary was absent from this Cloud cache, the generator chose the highest available cached binary version for that coordinate. Thus it is a reproducible local source/JVM classpath, not a substitute for a successful Gradle dependency report or Android package/signing validation.
- Product behavior and persisted settings are covered by local tests. Per-widget settings remain a design only as required.

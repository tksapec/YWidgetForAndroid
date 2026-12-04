# Batch 05 UI design and review notes

## Scope and invariant

This change improves the existing shared widget and settings screen. It does not add per-widget settings, new permissions, or new user-facing features. The widget provider metadata and the established 4x2 target, 250x110dp minimum, horizontal and vertical resizing, application identity, and signing configuration remain unchanged. `YWidgetContent` retains `SizeMode.Exact` and the `Header → divider → optional fresh rain banner → weighted scrollable news list → footer` hierarchy. The news count preference remains 3–8.

## Widget layout and priorities

| Region | Existing structure / updated behavior | Size and priority |
|---|---|---|
| Header | Yahoo! title and selected categories, weather state, refresh action. Long category labels use grapheme-safe truncation. Weather distinguishes disabled, not configured, loading, permission denied, stale data, and failure. | Full width, 12dp horizontal and 8dp plus style vertical outer padding. Refresh hit area remains 32dp to preserve the compact header and news region. Title truncates before weather/status/action. |
| Divider | Existing separator below the header. | 4dp preceding gap. |
| Rain alert | Appears only for an enabled, fresh alert. Text and rainfall/nearby meaning remain from the existing alert model; no thresholds or expiry policy changed. | Single-line 12sp bold, 4dp vertical and 8dp horizontal padding; absent when disabled, stale, or empty. |
| News | Existing weighted `LazyColumn`, or a one-line status/empty state. Existing selected display count is honored. | Receives remaining height; article text size and row spacing continue to follow the existing display style. Articles remain clickable. |
| Footer | Up to three configured launcher shortcuts, refresh/result state, today's date and “何の日” action. App labels are truncated by grapheme cluster and shortened more when all three slots are occupied. | One line at compact 10–11sp. Status distinguishes queued/retry, active, partial, failure, and stale state in text as well as color. |

The header keeps category, weather, and refresh controls visible. When space is tight, the category label is shortened first; the weather state is kept concise. The footer shortens launcher names to leave room for state and date actions. News titles are not removed to make room for always-visible new information. Rain uses only its existing freshness predicate, so stale rain data never occupies the news area.

## Settings screen structure

The existing single scrolling screen is organized into **ニュース表示**, **天気・雨予報**, **ランチャー**, **更新**, and **診断** sections. Existing options, defaults, and storage behavior are preserved. The settings stream now has Loading, Loaded, and Failed states so a default object cannot be edited and overwrite stored preferences before load completes. Fixed location text survives recomposition and configuration recreation until explicit save. Location permission is re-read on activity resume. Save, shortcut-slot, refresh scheduling, no-widget, and offline/queued outcomes receive explicit feedback. Category and radio choice rows expose control semantics and a 48dp minimum height; the last selected category cannot be deselected.

Explanatory text documents Yahoo rain opt-in and coordinate transmission, its approximate 15-minute cadence, WorkManager's timing guarantee limits, the 15-minute minimum periodic interval despite the 10-minute stored choice, and that state reset retains settings and cached content.

## Contrast and accessibility

Rain color choice is tested against the WCAG relative-luminance contrast formula with a 4.5:1 threshold for ordinary text. The red and deep-orange alert backgrounds use white text; orange and amber use the dark foreground. The same production helper is exercised by the tests. Non-color state labels are present for refresh/weather status.

Settings touch rows meet the 48dp target. Glance widget controls have tighter space constraints: the refresh action is 32dp and article/launcher/footer targets follow their compact rendered row bounds. This improves label semantics and avoids introducing unsupported custom accessibility APIs, but does not establish full 48dp targets for the widget. TalkBack order, rendered touch bounds, text scaling, and launcher-specific resizing still require device inspection.

Category, location, and launcher label clipping uses `BreakIterator` character boundaries; unit coverage includes combining marks, emoji modifiers, ZWJ emoji, flag sequences, Hangul, and Indic combining text.

## Verification boundary

The code and pure display-state rules compiled against the available Android API 35 stub and cached artifacts; tests validate layout-state decisions, status text, truncation, and color contrast. No Android emulator/device or supported Glance preview renderer was available for this batch. This document records the real source hierarchy and design decisions, not a rendered screenshot or a claim of visual confirmation. Actual widget sizes, launcher-specific resize behavior, dark/light host appearance, focus order, TalkBack, and real touch bounds remain for device verification.

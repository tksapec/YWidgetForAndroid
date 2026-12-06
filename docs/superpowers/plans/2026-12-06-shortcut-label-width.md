# Launcher shortcut label width Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Make footer app shortcuts easier to identify without changing widget dimensions or using multiple lines.

**Architecture:** Keep the existing one-line Glance footer and Unicode-safe truncation helper. Set the grapheme limit from populated slots and `LocalSize.current.width` (360dp threshold), then verify width-boundary cases with unit coverage and a target-device screenshot.

**Tech Stack:** Kotlin, AndroidX Glance, JUnit 4, Gradle.

**Spec:** `docs/superpowers/specs/2026-12-06-shortcut-label-width.md`

## Global Constraints

- Preserve application ID, version, signing, permissions, SDK, dependencies, widget metadata, settings and existing placements.
- Preserve the three shortcut slots and single-line footer.
- Keep the target Android device offline during install and UI checks; no provider requests.
- Do not uninstall, clear app data, push, trigger Actions, or edit a PR.

## Review Focus

- Wide widgets (>=360dp): limits are 5/6/7 clusters for three/two/one app shortcuts; zero uses 5.
- Narrow widgets (<360dp): limits are 3/4/5 clusters for three/two/one app shortcuts; zero uses 5.
- At exactly 360dp the wide-widget limits apply; status/date stay in the footer.
- Unicode graphemes: existing combining marks and joined emoji remain unbroken.
- Widget lifecycle: replacement preserves settings, widget ID, host and placement.

---

### Task 1: Widen one-line shortcut labels

**Files:**
- Modify: `app/src/main/java/com/tksapec/ywidget/widget/YWidget.kt`
- Test: `app/src/test/java/com/tksapec/ywidget/widget/WidgetDisplayStateTest.kt`

**Interfaces:**
- Consumes: existing `truncateWidgetLabel(value, maxClusters)` helper.
- Produces: internal `launcherLabelClustersForCount(appCount, widgetWidthDp)` policy used by `BottomActions`.

- [x] Add unit tests for wide (>=360dp) and narrow (<360dp) limits by app count, including 250dp, 359dp, exactly 360dp, and 371dp.
- [x] Run the focused test and confirm it fails because the policy is not defined.
- [x] Implement the width-aware policy and use it in the existing one-line button rendering.
- [x] Run focused and full JVM tests, Release Lint, signing report and Release build.
- [x] Independently review the source/test diff, then install the matching signed APK offline and verify the footer visually plus settings/widget preservation.
- [x] Update LOCAL-02 results/report with evidence and any untested scope.

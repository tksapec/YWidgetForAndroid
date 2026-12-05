# Batch 13 Local Handoff

## Reviewed source

The starting point was `renewal/develop` SHA `020244658368ff210b40bde2741c24bca1e1d302`. After ChatGPT review, use the exact final registered 40-character SHA supplied with the review disposition. Do not pull `main` or `review/instructions`, and do not use a moving branch name as the reviewed source.

Example in PowerShell after the review is approved:

```powershell
git fetch origin renewal/develop
git worktree add ..\YWidgetForAndroid-reviewed <EXACT_REVIEWED_SHA>
Set-Location ..\YWidgetForAndroid-reviewed
.\gradlew.bat testDebugUnitTest
.\gradlew.bat lintRelease
.\gradlew.bat assembleRelease
.\gradlew.bat signingReport
```

Replace `<EXACT_REVIEWED_SHA>` with the final commit recorded in the ChatGPT review; these commands are a future local checklist and were not run in Cloud. Use the repository's supported JDK/Android SDK and resolve any build issue before treating an APK as verified. Install/update on a test device without uninstalling the existing app or clearing application data; uninstalling removes widget placements and settings. Test manual SAF backup/restore, work scheduling, widget sizing/layout, location permission transitions, and provider attribution.

## Product and distribution gates

- Preserve 4x2, minimum 250x110 dp, `SizeMode.Exact`, existing news region/count and saved settings.
- Confirm Open-Meteo API plan and license suitability for intended public/commercial distribution; current use conditions have not been approved by this audit.
- Obtain/confirm permission and terms for displaying Yahoo News RSS content before public/commercial distribution.
- `allowBackup=false` OS/data-extraction policy remains a separate documented decision from manual SAF backup.
- Keep signing credentials private. The Yahoo application Client ID is treated as a public application identifier in the current repository; do not confuse it with a secret.
- Do not publish, release, or distribute until the above product/legal gates and local Android verification are complete.

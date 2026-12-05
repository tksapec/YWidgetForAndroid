# Batch 13 Final Review Findings

Base: `renewal/develop` at `020244658368ff210b40bde2741c24bca1e1d302`. This review builds on the prior batch reports and does not rewrite them.

## Fixed findings

| ID | Severity | Finding | Resolution / evidence |
|---|---|---|---|
| R-067 | P1 | Backup v1/v2 compatibility and nullable inheritance state could be lost; disabled personal records were omitted. | v2 carries exact nullable overrides while retaining effective values; v1 remains importable with legacy semantics; disabled mapped records are surfaced; backup tests pass. |
| R-068 | P1 | News history could ingest data for widgets/categories that had not effectively opted in. | Effective live-widget management settings gate history ingestion; ordinary shared cache still updates; opt-in transition regression test passes. |
| R-069 | P1 | SAF backup parser needed strict bounded UTF-8/size/complexity/duplicate-key handling. | Bounded input, strict UTF-8, depth/element limits, duplicate-key detection, zero-read handling, and atomic decode-before-apply; adversarial parser tests pass. Device SAF behavior remains unverified. |
| R-070 | P1 | Restore needed a consistent snapshot and ABA protection, atomic revalidation, and truthful scheduling/render results. | Snapshot revisions and per-widget scopes are atomically revalidated in DataStore; UI captures immutable assignments and reports persistence/schedule/render outcomes separately. |
| R-071 | P1 | Periodic refresh planning did not honor each owner's economy-adjusted interval across terminal failures. | Per-owner last-attempt timestamps and interval-aware news/weather planning; production `executeWeatherRefresh` integration coverage and retry pacing tests pass. Independent review found forecast-first-attempt throttle bypass after location resolution failure; forecast due condition now observes the location attempt interval and retains transient retry bypass. |
| R-072 | P2 | Backup v2 effective values could contradict nullable overrides, causing preview/restore disagreement. | Encoder validates each effective field against override-or-common source; inconsistent-profile rejection tests pass. |
| R-073 | P2 | Fixed-location persistence could be reported as failed if scheduling subsequently failed. | UI records successful persistence immediately and reports scheduling failure separately. Independent targeted re-review confirmed fix. |
| R-074 | P2 | Forecast attribution launch errors were not communicated. | Activity launch is guarded and returns a visible failure message. Independent targeted re-review confirmed fix. |
| R-075 | P2 | Historical Yahoo rain-alert specification described a public Client ID as a secret. | Specification and historical plan now explicitly mark the old secret-handling text/checks superseded; signing keys/passwords remain confidential. |
| DOC-01 | P2 | Historical rain-alert plan contradicted current Client ID configuration. | Marked historical/superseded and cross-linked current setup/spec. |
| DOC-02 | P3 | PowerShell handoff commands omitted `\` before `gradlew.bat`. | Corrected four command examples. |
| DOC-03 | P3 | Release instructions could pull old `main` instead of reviewed `renewal/develop` content. | `docs/RELEASE.md` now scopes its `main` example to legacy v1.2; reviewed content uses exact SHA in new handoff. |
| DOC-04 | P3 | Per-widget design document said feature was design-only after later implementation. | Marked historical and linked Batch 07 reports. |

## Residual conditions and limits

- No P0/P1/P2 implementation or documentation finding remains from the reviewed Batch 13 scope after corrections. Open external release gates remain: commercial/public use conditions for Open-Meteo Free and Yahoo RSS redistribution permission are not established by this code review. Resolve before public/commercial distribution.
- `android:allowBackup=false` remains an OS/data-extraction policy question distinct from the app's manual SAF backup. It is a prior documented compatibility decision; changing it would exceed this review's safe scope.
- Formal Gradle, Lint, APK/signing, real-device/Glance/WorkManager/SAF, live HTTP/provider, location-permission revocation, and battery behavior remain unverified in Cloud. Do not treat unit/fake coverage as those validations.
- This is an exhaustive tracked-path inventory, with review evidence/classification per path. Review depth varies by file as stated in the inventory; compilation and XML parsing are not claimed as semantic review.

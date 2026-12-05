# Widget Instance Settings Design

Historical design document. Individual widget settings and shared caches were implemented in subsequent Batch 07 work; see `BATCH-07A-REPORT.md`, `BATCH-07B-REPORT.md`, and `BATCH-07C-REPORT.md` for implementation and integration history. The design details below describe the original proposal and are not a statement that the feature remains unimplemented.

Status: historical proposal (Batch 04); later batches implemented per-widget behavior and changed the shared settings contract.

## Goal

Allow each placed widget instance to select its own news categories, display count/style, weather mode/location, refresh interval, and launcher shortcuts while preserving the current app-wide settings as the migration source and default for newly placed widgets.

## Identity and persistence

- Use the `AppWidgetManager` widget ID as the stable instance key. Never use the visible position, provider order, or a package name as identity.
- Store per-instance settings in a versioned instance record keyed by widget ID. Keep shared transport caches separate from user preferences.
- On first access for an existing widget ID, copy the current app-wide settings into the instance record exactly once. Later global changes must not overwrite a customized instance.
- Keep the present `widget_settings` DataStore names, types, and defaults readable during rollout. Do not rename, remove, or repurpose current keys in the same release.
- Use an explicit schema version and a pure, idempotent mapper for upgrades. Preserve unknown future fields where the serialization format allows it. Retain the prior app-wide values as a rollback source until the migration has shipped and been validated.

## Cache and work ownership

- Keep HTTP clients, host throttling, and parsed response caches shared. Cache entries must record their source and freshness; a per-widget view decides whether an entry satisfies its selected categories/location.
- Coalesce identical refresh requests across widgets by a normalized request key. A result may be shared only when its category/location inputs match.
- Track completion and retry state by service/request key. A failure for one widget's weather location must not mark another location fresh or cancel its work.
- Reconcile WorkManager requests against all live widget IDs. Removing one widget cancels only work that no remaining instance needs; removing the final widget awaits cancellation and clears orphaned work state.
- Never persist permission grants as instance settings. Current-location refresh must check current permission each time; a revoked permission leaves fixed-location instances untouched.

## UI and compatibility

- Keep the current app settings screen as the default template and offer an explicit instance selector/editor from the widget configuration flow.
- Existing widgets keep their current appearance and settings through upgrade. New widgets inherit a one-time snapshot of the current defaults.
- Removing an instance deletes its settings after confirming the widget ID is no longer installed. Cleanup must be serialized with widget creation and work reconciliation to avoid deleting a re-added ID.
- Keep the existing 4-by-2 widget size, 250-by-110 dp content bounds, tap targets, and settings labels unless a separate product change explicitly revises them.

## Privacy, battery, and validation

- Store only location inputs needed to reproduce the user's choice. Avoid writing coordinates or provider payloads into logs and diagnostics.
- Deduplicate network work and retain existing network constraints/backoff. Per-instance scheduling must not multiply polling for identical requests.
- Before implementation, test old settings migration, new-instance defaults, edits isolated between IDs, removal/re-add races, permission revocation, distinct locations, shared cache reuse, retry isolation, and upgrade rollback.
- Measure DataStore decode and widget render work with several instances; compute shared decoded data once per flow emission and keep each widget projection bounded.

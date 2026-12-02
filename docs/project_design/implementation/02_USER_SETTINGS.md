# 02 · User Settings

Profile lets the user edit their display name and view account email. It is reached through the Profile icon dropdown on the main screen. The dropdown also opens unified Personal Context and terminates the session through Log out. Preferences and other learned or manually entered user information belong to the same Personal Context collection, not a separate Preferences setting. [Authentication](01_AUTHENTICATION.md) owns session invalidation and [Personal Context](03_PERSONAL_CONTEXT.md) owns the unified collection.

## Layout and controls

Use the [shared visual design](UI_DESIGN.md). The examples illustrate the arrangement.

~~~text
Profile
[Back] Profile

Name       [ Ada               ]
Email      ada@example.com

[Cancel]                       [Save]

~~~

Use one scroll column with a fixed app bar, compact account identity card and fixed Cancel/Save actions above system and keyboard insets. Keep Save reachable, disable it when no valid change exists, and retain the draft with inline feedback when saving fails. Back or Cancel with unsaved changes opens a Keep editing / Discard confirmation. Log out is only in the main profile dropdown, not on this editor or a generic settings page. On a version conflict, reload the accepted name and version while keeping the draft. Let the user review and explicitly retry Save. Show loading on first fetch, keep loaded values during refresh, and indicate when the displayed balance is cached. Email is read-only with an accessible label. Personal Context is owned by the separate unified destination reached from the dropdown.

## Account and device ownership

The backend owns the accepted profile and balance. Trim the optional display name, limit it to 120 characters, and use neutral address when absent. Save only submitted writable fields and reject stale changes to the same field rather than overwriting a newer accepted edit. Balance changes are backend-owned, idempotent by operation identity and auditable. Repeat viewing or replay of existing content does not incur a generation charge. See the [decision register](README.md#open-product-decisions) for allowances and charging policy.

Device and delivery preferences are outside the ordinary Profile responsibilities. If later approved, they require an explicit destination rather than a general Settings domain.

## Acceptance scenarios

- **Given** a loaded account, **when** the name is saved, **then** the accepted profile refreshes and the payload cannot edit email or credits.
- **Given** a rejected save, **when** the server returns an error, **then** the screen retains the draft and offers a valid retry.
- **Given** the user opens Personal Context from the dropdown, **when** they edit a record and return, **then** its accepted or pending state matches the unified collection.

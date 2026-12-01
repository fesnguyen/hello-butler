# 02 · User Settings

Settings lets the user edit their display name, view account email and credits, open Preferences or Personal Context, adjust supported scheduled audio, and sign out. [Authentication](01_AUTHENTICATION.md) owns session invalidation. [Personal Context](03_PERSONAL_CONTEXT.md) owns preference records and edits.

## Layout and controls

Use the [shared visual design](UI_DESIGN.md). The examples illustrate the arrangement. Display sound controls when their corresponding delivery capabilities are functional.

~~~text
User Settings                    Sound & Voice
[Back] Settings                  [Back] Sound & Voice

Name       [ Ada               ]  Playback gain       70%
Email        ada@example.com      [──────●────]
Credits      100                  Automatic briefing speech     [On]
[Save]                            Automatic reminder speech     [Off]

Sound & Voice                  >
Preferences                    >
Personal Context               >
[Sign out]
~~~

Use one scroll column with a fixed app bar. Keep Save next to the account fields, disable it when no valid change exists, and retain the draft with inline feedback when saving fails. Confirm before discarding an unsaved edit. On a version conflict, reload the accepted name and version while keeping the draft. Let the user review and explicitly retry Save. Show loading on first fetch, keep loaded values during refresh, and indicate when the displayed balance is cached. Email and credits are read-only with accessible labels. Preferences opens the filtered context list with Add, Edit and Delete.

## Account and device ownership

The backend owns the accepted profile and balance. Trim the optional display name, limit it to 120 characters, and use neutral address when absent. Save only submitted writable fields and reject stale changes to the same field rather than overwriting a newer accepted edit. Balance changes are backend-owned, idempotent by operation identity and auditable. Repeat viewing or replay of existing content does not incur a generation charge. See the [decision register](README.md#open-product-decisions) for allowances and charging policy.

Playback gain and supported automatic speech choices are durable device settings. Gain is an accessible 0–100% control independent of system volume. While the user adjusts it, update the active preview gain and stop and release the bundled preview when adjustment ends, the user leaves, or focus is lost. Persist changes, recheck applicable preferences at execution, and prevent obsolete pending auto-starts. Explicit briefing playback is a separate user action. Scheduled notifications and text remain eligible when automatic speech is disabled. See [Event Execution](08_EVENT_EXECUTION.md) for preparation and playback.

## Acceptance scenarios

- **Given** a loaded account, **when** the name is saved, **then** the accepted profile refreshes and the payload cannot edit email or credits.
- **Given** a rejected save, **when** the server returns an error, **then** the screen retains the draft and offers a valid retry.
- **Given** the user opens Preferences, **when** they edit a record and return, **then** its accepted or pending state matches Personal Context.
- **Given** an eligible briefing is due with automatic speech disabled, **when** it executes, **then** supported text and notifications remain available without auto-starting playback.
- **Given** the slider is adjusted, **when** the preview loses focus or the screen closes, **then** audio stops and the gain remains saved.

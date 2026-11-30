# 04 · Personal Context

## Objective and scope

Let Butler learn relevant facts, routines, preferences, commitments and temporary circumstances from conversation. Let users view, add, correct or remove the same information directly. Notes and Preferences are convenient views within that model. [Events](05_DAILY_EVENT_MANAGEMENT.md) owns its derived Upcoming view and [Settings](02_USER_SETTINGS.md) its entry points.

## V1 behavior assessment

- Retain direct Notes and Preferences with Add/Edit/Delete, concise rows and quick Notes entry. V1's manageable subset is exposed by `list_context`, `save_context` and `delete_context`; V2 also exposes relevant learned routines, commitments and temporary context under Personal Context. [V1 SavedContextEditor.kt](../../../client/app/src/main/java/com/hellobutler/app/ui/settings/SavedContextEditor.kt) · [V1 App.kt quick-note destination](../../../client/app/src/main/java/com/hellobutler/app/ui/App.kt) · [V1 user_settings.py](../../../backend/app/application/user_settings.py)
- Retain normalized calendar periods and occurrence scope as business ideas. Replace implementation-specific parsing or text matching with stable-ID, revision-checked operations. [V1 normalize_context_period](../../../backend/app/application/context_temporal.py) · [V1 context actions](../../../backend/app/application/butler/actions/user_context.py)

## Detailed UI design

| Surface | Header | Body | Footer and states |
|---|---|---|---|
| Personal Context | Back, title, Add | Vertically scroll grouped lists for Notes, Preferences, Personal information, Routines, Commitments and Temporary circumstances. Row shows content first and optional dates or recurrence below | Empty group has one Add affordance. Pending local edits have a small “Pending sync” label. Load cached rows first; show Retry if refresh failed |
| Context editor | Back, **Add** or **Edit** with category | Category, multiline content, and applicability controls only when relevant, including local dates, optional time, recurrence or scope | Cancel and Save; existing records offer Delete and confirmation. Keep active field and errors above the keyboard |
| Quick Note | Title and Close in compact sheet/overlay | Focused multiline Note editor. A main-app Notes entry may show recent saved notes below the same editor when space permits | Save remains disabled for whitespace-only drafts. Show Saving, Saved locally, or a recoverable error near the footer |

Dates appear in the user's locale. An indefinite preference does not show empty date fields. Show active choices with semantics and text, and allow wrapping at large font sizes. A stale conflict shows the pending proposal and current accepted value, with an explicit way to review rather than an unexplained reversion.

## Detailed user interaction

| Action | Processing and immediate feedback | Success, failure and shared effect |
|---|---|---|
| Add or edit a record | Open appropriate category/form, preserve draft on validation failure. Trim and validate content and bounds | Use one direct data mutation. On local save, show the new value and pending if offline. Later acceptance clears pending and reevaluates only affected future occurrences |
| Delete existing record | Show confirmation with label and affected scope. Update list on durable local acceptance | Accepted removal stays removed after stale sync. Historical Daily Events remain. Confirmation cancellation makes no change |
| Use Quick Note or widget Note | Open text-focused editor. Save to the same Notes view, disable duplicate submit | Show saved or pending and close when appropriate. Failure leaves draft and a retry affordance |
| Tell Butler “Tomorrow wake me at seven” | Use normal conversation, infer date in the user's zone, propose temporary exception | Tomorrow changes, regular preference survives. If essential scope is unclear, ask only for that detail |
| Correct a fact or commitment | Resolve the intended stable record and scope. Show actual result in conversation or context editor | Correct the existing fact or occurrence where intended. Surface conflicts on changed revisions and preserve unrelated records |

## Business rules

Use relevant and currently applicable records for the target date. Preserve future records and uncertainty. Indefinite facts and preferences stay until corrected or demonstrably irrelevant. Cleanup of expired context never deletes historical daily occurrences. Note text uses the user's perspective. Saving a Note does not convert it into a preference. Use the V1 text validation baseline of 1–10,000 characters after trimming and report actual server validation inline. The assistant may infer reasonable categories and validity from explicit statements. Explicit correction outranks inference. Occurrence edits and series edits remain separate; a limited exception does not rewrite a recurring baseline.

## Execution flows

Resolve identity, source, category and intended effective interval → validate account, fields, scope and base revision → apply local optimistic record and pending operation atomically for direct edits → backend accepts or returns conflict → reconcile record and views. Upcoming derives from accepted context with pending state where available. Generated events and prepared content are reconsidered only within the affected scope. Natural interaction supplies an authorized proposal through the same validation path.

## Information and state requirements

Stable context ID and account; content, semantic category and optional subtype such as Note; optional local start/end dates and recurrence, occurrence exception identity, base revision, deletion and pending state. Store original user meaning where normalization is useful without duplicating entries as structured and unstructured copies. Distinguish future, active and expired applicability from pending/synced/conflicted/deleted state.

## Edge cases and recovery

A five-day temporary circumstance still applies through day five even when it leaves Upcoming that day. “From now on” modifies the usual rule. “Tomorrow” applies only tomorrow. A stale AI decision cannot undo an offline correction. If a delete is rejected by the backend, show the latest accepted state with an explicit conflict instead of silently resurrecting or dropping the user's intention. Save progress survives restart. Reconcile source edits with explicit daily overrides.

## Acceptance scenarios

- **Given** usual wake time 06:00, **When** tomorrow is corrected to 07:00, **Then** tomorrow uses 07:00 and the following day still uses 06:00.
- **Given** a note entered from the widget offline, **When** Save succeeds locally, **Then** Settings shows the same note as pending and reconnection syncs it once.
- **Given** a gym series with a daily override on Wednesday, **When** the series is shifted, **Then** in-scope occurrences update and Wednesday's explicit override survives.
- **Given** a completed event from an expired commitment, **When** context cleanup runs, **Then** the historical daily event stays visible.

## Implementation boundaries and verification

Direct edits require no AI. Backend owns accepted revisions and eligibility. Client owns durable pending changes and conflict display. Test temporal boundaries, explicit corrections, duplicates, and stale mutation conflict. Verify quick note, resize/keyboard, empty group, offline edit/restart and shared widget/settings record on Android. Uncertain expiration and memory confidence remain [open](README.md#open-product-decisions).

# 03 · Personal Context

## Objective and scope

Let Butler learn relevant facts, routines, preferences, commitments and temporary circumstances from conversation. Let users view, add, correct or remove the same information directly. Facts and preferences share one unified Personal Context collection; Butler-learned and manually entered records have identical ownership and editing behavior. [Events](05_DAILY_EVENT_MANAGEMENT.md) owns its derived Upcoming view and [User Settings](02_USER_SETTINGS.md) owns the Profile entry to Personal Context.

## Detailed UI design

Use the [shared UI conventions](UI_DESIGN.md). The wireframes show the proposed screen treatment.

| Surface | Header | Body | Footer and states |
|---|---|---|---|
| Personal Context | Back, title, Add | Vertically scroll one unified list. Row shows natural-language content first and optional temporal details below. Butler origin is not shown as a separate category or navigation mode | Empty list offers Add. Pending local edits have a small “Pending sync” label. Load cached rows first; show Retry if refresh failed |
| Context editor | Back, **Add** or **Edit** with category | Category, multiline content, and applicability controls only when relevant, including local dates, optional time, recurrence or scope. A one-date exception can be skipped or restored | Cancel and Save; existing records offer Delete and confirmation. Keep active field and errors above the keyboard |

Dates appear in the user's locale. An indefinite preference does not show empty date fields. Show active choices with semantics and text, and allow wrapping at large font sizes. A stale conflict shows the pending proposal and current accepted value, with an explicit way to review rather than an unexplained reversion.

### List, editor and conflict wireframes

~~~text
+--------------------------------+    +--------------------------------+
| [Back] Personal Context  [Add] |    | [Back] Edit routine            |
+--------------------------------+    +--------------------------------+
| Personal Context                |    | Category    Routine        [v] |
|                                |    | Description                    |
| Preferences                    |    | [ I work from 09:00 to 18:00 ] |
| Buy charger    Pending sync >  |    | Starts on   [1 December]       |
|                                |    | Repeats     [Mon–Fri]          |
| Preferences                    |    | Ends        [No end]           |
| I prefer waking at 06:00    >  |    |                                |
|                                |    | [Delete]                       |
| Routines and commitments       |    +--------------------------------+
| Work · Mon–Fri              >  |    | [Cancel]              [Save]   |
| Day off · 4 December        >  |    +--------------------------------+
+--------------------------------+
~~~

~~~text
+--------------------------------+
| Review sync conflict            |
| Accepted text | Your draft      |
| [Keep accepted]   [Review edit] |
+--------------------------------+
~~~

The main profile dropdown opens the unified Personal Context list. Back or Cancel from a changed editor asks Keep editing or Discard. Add starts the same editor with a documented default category for ordinary information. Temporary context shows a date range instead of recurrence by default. Routines can show repeat controls. The list, fields and review body scroll below a fixed header, and editor actions remain reachable above the IME.

~~~text
Add temporary context                 Unified Personal Context
+--------------------------------+    +--------------------------------+
| [Back] Add context             |    | [Back] Personal Context  [Add] |
| Category [Temporary       v]   |    |                                |
| [ Taking a few days off    ]   |    |                                |
| Starts [4 Dec]  Ends [6 Dec]   |    | I prefer waking at 06:00    >  |
+--------------------------------+    | I enjoy walking in the park >  |
| [Cancel]         [Save]        |    +--------------------------------+
+--------------------------------+
~~~

## Detailed user interaction

| Action | Processing and immediate feedback | Success, failure and shared effect |
|---|---|---|
| Add or edit a record | Open appropriate category/form, preserve draft on validation failure. Trim and validate content and bounds | Use one direct data mutation. On local save, show the new value and pending if offline. Later acceptance clears pending and reevaluates only affected future occurrences |
| Delete existing record | Show confirmation with label and affected scope. Update list on durable local acceptance | Accepted removal stays removed after stale sync. Historical Daily Events remain. Confirmation cancellation makes no change |
| Tell Butler “Tomorrow wake me at seven” | Use normal conversation, infer date in the user's zone, propose temporary exception | Tomorrow changes, regular preference survives. If essential scope is unclear, ask only for that detail |
| Correct a fact or commitment | Resolve the intended stable record and scope. Show actual result in conversation or context editor | Correct the existing fact or occurrence where intended. Surface conflicts on changed revisions and preserve unrelated records |

## Business rules

Use relevant and currently applicable records for the target date. Preserve future records and uncertainty. Indefinite facts and preferences stay until corrected or demonstrably irrelevant. Cleanup of expired context never deletes historical daily occurrences. Store context text from the user's perspective. Require 1–10,000 characters after trimming and report actual server validation inline. The assistant may infer reasonable categories and validity from explicit statements. Explicit correction outranks inference. Occurrence edits and series edits remain separate; a limited exception does not rewrite a recurring baseline. A one-date exception may replace the baseline occurrence or set `suppressed=true` to skip it; suppression is valid only with an exception identity and does not appear as an Upcoming activity.

## Execution flows

Resolve identity, source, category and intended effective interval → validate account, fields, scope and base revision → apply local optimistic record and pending operation atomically for direct edits → backend accepts or returns conflict → reconcile record and views. Upcoming derives from accepted context with pending state where available. Generated events and prepared content are reconsidered only within the affected scope. Natural interaction supplies an authorized proposal through the same validation path.

## Information and state requirements

Stable context ID and account; content, semantic category; optional local start/end dates and recurrence, occurrence exception identity, base revision, deletion and pending state. Store original user meaning where normalization is useful without duplicating entries as structured and unstructured copies. Distinguish future, active and expired applicability from pending/synced/conflicted/deleted state.

## Edge cases and recovery

A five-day temporary circumstance still applies through day five even when it leaves Upcoming that day. “From now on” modifies the usual rule. “Tomorrow” applies only tomorrow. A stale AI decision cannot undo an offline correction. If a delete is rejected by the backend, show the latest accepted state with an explicit conflict instead of silently resurrecting or dropping the user's intention. Save progress survives restart. Reconcile source edits with explicit daily overrides.

## Acceptance scenarios

- **Given** usual wake time 06:00, **When** tomorrow is corrected to 07:00, **Then** tomorrow uses 07:00 and the following day still uses 06:00.
- **Given** a preference edited offline, **When** Save succeeds locally, **Then** Personal Context shows the same record as pending and reconnection syncs it once.
- **Given** a gym series with a daily override on Wednesday, **When** the series is shifted, **Then** in-scope occurrences update and Wednesday's explicit override survives.
- **Given** a recurring gym commitment, **When** today's occurrence is skipped, **Then** Upcoming omits it today and the baseline gym remains applicable on later dates.
- **Given** a completed event from an expired commitment, **When** context cleanup runs, **Then** the historical daily event stays visible.

## Implementation boundaries and verification

Direct edits require no AI. Backend owns accepted revisions and eligibility. Client owns durable pending changes and conflict display. Test temporal boundaries, explicit corrections, duplicates, and stale mutation conflict. Verify resizing, keyboard behavior, empty groups, offline edit/restart and the unified Personal Context view on Android. Uncertain expiration and memory confidence remain [open](README.md#open-product-decisions).

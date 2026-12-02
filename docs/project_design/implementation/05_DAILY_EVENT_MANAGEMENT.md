# 05 · Daily Event Management

## Objective and scope

Provide a dedicated surface to view, create, edit, move, cancel, delete and correct Daily Events, plus view or manage context-derived Upcoming commitments. [Event Execution](08_EVENT_EXECUTION.md) owns reminders and completion prompt delivery. [Conversation](04_NATURAL_INTERACTION.md) renders event projections and quick confirmation. [Task Fulfillment](06_BUTLER_TASK_FULFILLMENT.md) handles natural requests for the same operations.

## Detailed UI design

Use the [shared UI conventions](UI_DESIGN.md). The approved main screen treatment is defined in UI_DESIGN.md. Upcoming is a vertical commitment list, never horizontal date tiles. Conflict review is a synchronization or validation state, not an event type.

| Position | Daily Events screen | Event editor |
|---|---|---|
| Header | Butler identity, informational local weekday and date, Add Event and Profile dropdown | Back, **New event** or **Event details** |
| Scroll body | Timed rows in ascending schedule order, then Anytime rows in stable order. Time or approximate label on leading edge, title/description center, status and Configure on trailing edge. Reminder lead visible below title. **Upcoming** section follows, with date and Ongoing labels | Title, multiline description, local date, optional start, optional duration or end with clear action, classification, reminder toggle/lead. For existing achievable events show selected **Completed**/**Not completed** and unknown state when unset. For briefing events show delivery state and **View briefing** |
| Footer | Empty state offers **Add event**. Refresh feedback is inline, cached plan stays visible. Upcoming has its own empty state | **Cancel**, **Save**. Existing records offer **Cancel event** and **Delete** as separate actions, with explicit confirmation. Footer stays reachable above IME and system insets |

Read-only text and playback for a briefing use the shared detail surface. Configure opens the editor with current revision and values. Back or Cancel with a changed draft offers Keep editing or Discard. Tapping an error moves focus to the affected input or opens conflict review. Hours and dates use localized pickers with a text entry alternative. Compact layouts allow cards to wrap metadata/actions and dialogs to scroll. Mark selected and pending states in text/semantics. On invalid input keep the draft and focus the first invalid field.

### List, editor and commitment wireframes

~~~text
+-------------------------------------+    +------------------------------------+
| [Back] Daily Events          [Add]  |    | [Back] Edit event                  |
|     Monday, 30 November             |    +------------------------------------+
+-------------------------------------+    | Title       [ Morning exercise  ]  |
| Today                      scroll   |    | Description [                   ]  |
| 06:30–06:45  Morning exercise  [⋮]  |    | Date        [ 30 November       ]  |
| [Reminder 5 min]      Unknown       |    | Start       [ 06:30 ]      [Clear] |
|                                     |    | End         [ 06:45 ]      [Clear] |
| 09:00–12:00  Morning work      [⋮]  |    | Duration    15 min (derived)       |
|                         Completed   |    | [Use duration instead]             |
| 13:00–18:00  Afternoon work    [⋮]  |    | Achievable                    On   |
|                     Not completed   |    | Reminder                      On   |
| 22:00        Evening Summary   [⋮]  |    | Notify [ 5 minutes before      ]   |
|                    Delivery pending |    | [Completed] [Not completed]        |
|------------------------------------ |    | [Cancel event]          [Delete]   |
| Upcoming                            |    +------------------------------------+
| 1–4 Dec     Gym · Ongoing      [>]  |    | [Cancel]                  [Save]   |
+-------------------------------------+    +------------------------------------+
~~~

Add uses the same editor with blank fields, the selected date, and no existing-event actions. End or Duration can be entered or cleared. Show only one editable timing representation at a time so the linked value cannot conflict. A non-achievable briefing row shows delivery status, and its details show View briefing in place of the achievement controls. Reminder lead is visible and editable when enabled and a valid start exists.

~~~text
Recurring commitment                 Destructive confirmation
+------------------------------------+    +------------------------------------+
| [Back] Upcoming commitment         |    | Delete Morning exercise?           |
| Scope                              |    | Removes its timeline block and     |
| (o) This one  ( ) Entire series    |    | current notification.              |
| Title · Dates · Start / End        |    | [Keep event]             [Delete]  |
| [Skip] [Remove]  [Cancel]   [Save] |    +------------------------------------+
+------------------------------------+
~~~

The cancellation dialog uses **Cancel event**, explains that its lifecycle row is retained, and removes active delivery. Switching recurring scope changes the confirmation copy and the affected dates. The list body shows a progress indicator while loading, “No events for this date” with Add after a successful empty load, and Retry with a concise error on load failure. Keep cached rows visible on refresh failures. The Upcoming heading and its own empty state remain below daily content.

~~~text
Add with optional timing              Cancel existing event
+------------------------------------+    +------------------------------------+
| [Back] New event                   |    | Cancel Morning exercise?           |
| Title [ Grocery shopping        ]  |    | Keep it in Daily Events as         |
| Date  [ 30 November             ]  |    | cancelled and stop its delivery.   |
| Start [ 18:00 ]                    |    | [Keep event]       [Cancel event]  |
| End or duration [ Optional      ]  |    +------------------------------------+
| Reminder [On]   Lead [ 5 min    ]  |
+------------------------------------+
| [Cancel]                    [Save] |
+------------------------------------+
~~~

## Detailed user interaction

| Action | Feedback and processing | Outcomes and shared effects |
|---|---|---|
| Tap Add, enter details and Save | Disable duplicate saves. Validate title and optional time fields together before accepting | Create one stable occurrence, update chronological list, project into the timeline under its visibility policy and schedule any eligible phases. Failures preserve draft |
| Open Configure and edit title/description | Show current values and local validation | Same ID and achievement. Refresh projections, eligible notification text and prepared narration as needed |
| Change date, start, duration/end or lead time | Show the changed schedule in the editor. Clearing end/duration leaves it unknown. Disable reminder before save if no eligible start is set | Same ID and achievement on accepted reschedule. Old alarms/phase work become stale, current schedule is reconciled, and the block moves according to the approved anchor |
| Tap Cancel event or Delete | Confirm chosen action and show pending if offline | Cancellation keeps the lifecycle record marked cancelled. Deletion hides the record and removes its block. Both withdraw notification/audio work and prevent auto-planning resurrection |
| Tap a completion choice in details | Indicate current selection and update the event immediately after durable local success | Conversation and notifications reflect the same status. Correction stays available. Delivery outcome stays separate |
| Edit an upcoming commitment | Choose scope first when recurring, then title/date/time or removal action | Update originating context or its exception via [Personal Context](03_PERSONAL_CONTEXT.md). Surface conflicts and keep unrelated occurrences unchanged |

## Business rules

A Daily Event owns title, description, date, optional start/end/duration, achievement classification, reminder settings and current achievement. When duration or end is provided validate against start and use it when eligible. Do not invent an end or use a title as identity. A time-less activity can be saved and has no advance trigger until a usable start exists. A timed event's reminder lead must be at least 5 minutes before start; a zero lead is rejected. The default lead is 5 minutes. Reminders require an exact start time.

Approved decisions (product approval, 2026-12-01): event blocks appear immediately after creation in this milestone. Timeline order uses scheduled start, then a deterministic tie-breaker (event ID); Anytime events follow timed events in a stable order (title, then ID). Events with a known end become eligible for automatic achievement resolution after their end; automatic execution belongs to the next milestone. Events without an end require manual achievement updates. Users may correct achievement at any time. Converting an existing event between achievable and assistance classifications is not supported. Daily Events never extend overnight: start and end must share the same local calendar day, and cross-midnight schedules are rejected rather than split. Pending clarification eligibility is unchanged. Achievable events track unknown/completed/not completed independently of active/cancelled/deleted lifecycle. Non-achievable assistance events track delivery without completion actions. Preserve achievement on ordinary edits and reschedules. Where a work routine has distinct sessions, give each its own event ID. Changing the first cannot complete the second. Conversion of an existing event's classification requires product approval.

Upcoming presents individual plain-language commitments in a vertical list, with relative dates and ranges based on the profile timezone (device timezone until selected). Upcoming includes future time-bound context and Ongoing context extending beyond today, evaluated in the user's local date. Context ending today still influences planning today. Upcoming is derived, and an entry such as a day-off period may influence planning without becoming a Daily Event.

## API and synchronization contract

The authenticated backend exposes `GET /account/events?day=YYYY-MM-DD` for one ordered date and `GET /account/events/snapshot` for the complete account projection, including tombstones. `GET /account/context/upcoming?day=...&through=...` returns derived `{record, occurrence_date}` values for applicable routines, commitments and temporary context; the inclusive range defaults to 30 days and is capped at 366 days. Upcoming is never copied into Daily Event storage.

`PUT /account/events/mutations/{operation_id}` accepts one `create`, `update`, `cancel`, `delete` or `correct_achievement` operation. Existing-record operations name `event_id` and `expected_revision`; the backend assigns create IDs. Update `changes` contain only edited fields: omitted fields remain unchanged and explicit `null` clears nullable values. The idempotency fingerprint distinguishes those forms. Replaying the same operation ID and payload returns the original `EventResult`; a different payload under that identity is rejected. Accepted, conflict and business-invalid outcomes carry an optional record and stable reason, while malformed requests use HTTP validation errors. The complete request/response schema is defined by the backend Pydantic contracts and summarized in [development setup](../../DEVELOPMENT.md#daily-events-and-butler-task-fulfillment-backend).

Reminders are off unless explicitly enabled or a lead is supplied. Enabling without a lead selects five minutes; leads below five are invalid, there is no maximum, and only exact starts are eligible. Configuration is persisted, but delivery is not part of this milestone. A source-derived create identifies an applicable account-owned routine, commitment or temporary context. Its source occurrence key is unique per context and defaults to the event's local date; manual events have no source. One-date Personal Context adjustments use existing `exception_to` semantics, leaving the baseline and unrelated dates intact; a suppressed one-date exception represents skipping that occurrence.

Android stores accepted event records and immutable submitted operations in account-scoped Room rows. A request whose result is uncertain retains its operation ID and exact payload; subsequent edits become follow-up intent and are applied against the receipt's accepted revision. Snapshot reconciliation includes tombstones so a stale response cannot resurrect a deleted event. Daily Events and conversation projections are read from these shared local rows.

## Execution flows

Direct edit or validated Butler decision → identify event/account with revision and intended occurrence scope → validate → persist accepted edit and durable pending sync if local → refresh Daily Events and event projections → reconcile changes to notification, alarms and audio → refresh affected personalized content if material. Conflict response keeps user intent for review and never silently applies an older revision.

## Information and state requirements

Stable event ID and optional source context/occurrence key, account, title, optional description/date-bound schedule fields, precision, classification and achievement, reminder settings, lifecycle, revision and explicit overrides. Date is required for a Daily Event; times and duration are optional. Capture tombstone/cancellation identity long enough to stop stale synchronization and regeneration. Rendering derived Upcoming and conversation does not create editable copies.

## Edge cases and recovery

Moving an already completed event keeps Completed and avoids asking the user to repeat the known achievement. A transition to known end enables scheduling an eligible completion phase on an unresolved event, subject to policy. Removing end withdraws that trigger. Reject a stale alarm from a previous schedule. A late AI proposal based on stale event state cannot overwrite an offline edit. For a fixed meeting conflict, preserve both known commitments and expose the conflict instead of silently moving one. Conflicting manual edits remain visible as pending intent until resolved.

## Acceptance scenarios

- **Given** Morning exercise at 06:30–06:45 marked Completed, **When** moved to 07:30–07:45, **Then** its ID and achievement survive, projections re-evaluate position, and 06:25/06:45 triggers cannot deliver.
- **Given** a 19:00 Reading event with no end, **When** saved, **Then** the event is valid, shows no end and uses only approved scheduling phases.
- **Given** two separate work sessions, **When** Morning work is completed, **Then** Afternoon work remains unknown.
- **Given** a deleted recurring occurrence, **When** a stale sync response and a nightly retry arrive, **Then** neither restores the event, block or notification.

## Implementation boundaries and verification

Backend owns acceptance and cross-record scope. Client owns direct editor, pending-state rendering and local schedule reconciliation. Share validation with Butler mutations; keep the capture UI free of event editors. Test revisions, source-occurrence identity, duration validation and tombstones. Verify date/time, cancellation/delete, offline edits and cross-surface correction on Android. See the [roadmap](README.md#open-product-decisions) for cross-midnight time entry, classification conversion and anchor policy.

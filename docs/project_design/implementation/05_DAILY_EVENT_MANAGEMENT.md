# 05 · Daily Event Management

## Objective and scope

Provide a dedicated surface to view, create, edit, move, cancel, delete and correct Daily Events, plus view or manage context-derived Upcoming commitments. [Event Execution](08_EVENT_EXECUTION.md) owns reminders and completion prompt delivery. [Conversation](03_NATURAL_INTERACTION.md) renders event projections and quick confirmation. [Task Fulfillment](06_BUTLER_TASK_FULFILLMENT.md) handles natural requests for the same operations.

## V1 behavior assessment

- Keep the compact time/title/description hierarchy, labeled status, Configure affordance, event dialog and brief text entry. V1 applies the same planned/completed/skipped controls even to special events. V2 exposes achievement only on achievable records, and keeps cancellation and delivery separate. [V1 DailyEventCard and EventDetailDialog](../../../client/app/src/main/java/com/hellobutler/app/ui/main/EventComponents.kt)
- Keep the Upcoming section and the V1 “This one”/“Entire series” scope selector. Retire the V1 Recreate plan action. [V1 UpcomingEventDialog](../../../client/app/src/main/java/com/hellobutler/app/ui/main/EventComponents.kt) · [V1 MainViewModel](../../../client/app/src/main/java/com/hellobutler/app/ui/main/MainViewModel.kt) · [V1 Upcoming derivation](../../../backend/app/application/upcoming.py)

## Detailed UI design

| Position | Daily Events screen | Event editor |
|---|---|---|
| App bar | Back to conversation, **Daily Events**, selected local date, Add action | Back, **New event** or **Event details** |
| Scroll body | Timed rows in ascending schedule order, then Anytime rows in stable order. Time or approximate label on leading edge, title/description center, status and Configure on trailing edge. Reminder lead visible below title. **Upcoming** section follows, with date and Ongoing labels | Title, multiline description, local date, optional start, optional duration or end with clear action, classification, reminder toggle/lead. For existing achievable events show selected **Completed**/**Not completed** and unknown state when unset. For briefing events show delivery state and **View briefing** |
| Footer | Empty state offers **Add event**. Refresh feedback is inline, cached plan stays visible. Upcoming has its own empty state | **Cancel**, **Save**. Existing records offer **Cancel event** and **Delete** as separate actions, with explicit confirmation. Footer stays reachable above IME and system insets |

Read-only text and playback for a briefing use the shared detail surface. Configure opens the editor with current revision and values. Back or Cancel with a changed draft offers Keep editing or Discard. Tapping an error moves focus to the affected input or opens conflict review. Hours and dates use localized pickers with a text entry alternative. Compact layouts allow cards to wrap metadata/actions and dialogs to scroll. Mark selected and pending states in text/semantics. On invalid input keep the draft and focus the first invalid field.

## Detailed user interaction

| Action | Feedback and processing | Outcomes and shared effects |
|---|---|---|
| Tap Add, enter details and Save | Disable duplicate saves. Validate title and optional time fields together before accepting | Create one stable occurrence, update chronological list, project into the timeline under its visibility policy and schedule any eligible phases. Failures preserve draft |
| Open Configure and edit title/description | Show current values and local validation | Same ID and achievement. Refresh projections, eligible notification text and prepared narration as needed |
| Change date, start, duration/end or lead time | Show the changed schedule in the editor. Clearing end/duration leaves it unknown. Disable reminder before save if no eligible start is set | Same ID and achievement on accepted reschedule. Old alarms/phase work become stale, current schedule is reconciled, and the block moves according to the approved anchor |
| Tap Cancel event or Delete | Confirm chosen action and show pending if offline | Cancellation keeps the lifecycle record marked cancelled. Deletion hides the record and removes its block. Both withdraw notification/audio work and prevent auto-planning resurrection |
| Tap a completion choice in details | Indicate current selection and update the event immediately after durable local success | Conversation and notifications reflect the same status. Correction stays available. Delivery outcome stays separate |
| Edit an upcoming commitment | Choose scope first when recurring, then title/date/time or removal action | Update originating context or its exception via [Personal Context](04_PERSONAL_CONTEXT.md). Surface conflicts and keep unrelated occurrences unchanged |

## Business rules

A Daily Event owns title, description, date, optional start/end/duration, achievement classification, reminder settings and current achievement. When duration or end is provided validate against start and use it when eligible. Do not invent an end or use a title as identity. A time-less activity can be saved and has no advance trigger until a usable start exists. A timed event's lead may be zero for a start-time reminder. The applicable range/default is pending approval. Achievable events track unknown/completed/not completed independently of active/cancelled/deleted lifecycle. Non-achievable assistance events track delivery without completion actions. Preserve achievement on ordinary edits and reschedules. Where a work routine has distinct sessions, give each its own event ID. Changing the first cannot complete the second. Conversion of an existing event's classification requires product approval.

Upcoming includes future time-bound context and Ongoing context extending beyond today, evaluated in the user's local date. Context ending today still influences planning today. Upcoming is derived, and an entry such as a day-off period may influence planning without becoming a Daily Event.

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

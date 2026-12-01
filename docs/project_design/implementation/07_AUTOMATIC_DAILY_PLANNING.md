# 07 · Automatic Daily Planning

## Objective and scope

Prepare the user's next local day automatically during the night and maintain only affected portions after changes. Recover useful remaining events after failure. Own plan orchestration and accepted occurrence relationships. [Personal Context](03_PERSONAL_CONTEXT.md) owns applicability, [Daily Events](05_DAILY_EVENT_MANAGEMENT.md) owns direct edits, and [Morning Brief](09_MORNING_BRIEF.md) owns personalized briefing content and presentation.

## V1 behavior assessment

- V1's `prepare` loads inputs, normalizes the proposed schedule, generates the Morning Brief in a separate call, then persists the schedule and briefing together. Keep the use of existing events and applicable context, the separation of normalization and persistence, and targeted recovery. [V1 planning/service.py](../../../backend/app/application/planning/service.py)
- V1 exposes client nightly synchronization and a manual `recreateTodayPlan` action. V2 starts scheduled preparation on the backend independently of the device and removes the manual generate/recreate affordance. [V1 NightlyPlanSync.kt](../../../client/app/src/main/java/com/hellobutler/app/execution/NightlyPlanSync.kt) · [V1 MainViewModel.kt](../../../client/app/src/main/java/com/hellobutler/app/ui/main/MainViewModel.kt)

## Detailed UI design

Use the [shared UI conventions](UI_DESIGN.md). The wireframes show the proposed screen treatment.

| Region | Normal | Not yet prepared / unavailable |
|---|---|---|
| Daily Events app bar | Selected local date, prevailing navigation and Add | Date and Add stay available. No Generate or Recreate action |
| Above event rows | Usual date and chronological schedule from Daily Events | Inline “Plan is being prepared” only for known pending preparation. With no cached results offline, “Connect to refresh”. On failure with cache keep rows and show refresh status |
| Event list and footer | Show timed and Anytime rows. Mark user edits as defined in Daily Events | Show available explicit or cached events even when preparation is incomplete. Allow data refresh and manual Add; refresh never requests planner execution just because it was tapped |

The plan is a view of occurrences. No separate mandatory review, confirmation or onboarding form appears. Timelines and screen-reader state derive from the shared data. Changing date or returning to the screen preserves the appropriate scroll position.

### Shared Daily Events variant

Use the [Daily Events wireframes](05_DAILY_EVENT_MANAGEMENT.md#list-editor-and-commitment-wireframes). Planning changes the inline status between the fixed date bar and scrolling event list.

~~~text
| [Back] Daily Events          [Add] |
|       Tuesday, 1 December          |
+------------------------------------+
| Plan is being prepared…            |
| 10:00   Client call         [⋮]    |
|     (existing available event)     |
~~~

If data refresh fails, replace this status with **Could not refresh · Retry** and keep available rows. Retry reloads data. There is no manual plan action.

## Detailed user interaction

| Scenario | Feedback and processing | Observable effect |
|---|---|---|
| Open Daily Events after waking | Render local rows first and sync accepted changes | See the prepared day without pressing any generation button. A device that was offline overnight picks up accepted plan and resources when available |
| Add a fixed commitment or change tomorrow's wake time | Show usual pending save in owning view | Only affected occurrences, briefing revisions and schedules change. Unrelated user edits stay |
| No plan after a temporary outage | Render available events and preparation/refresh status if known | Backend retries while useful and can prepare remaining current-day activities. No expired automatic alerts. Refresh retrieves data only |
| Two fixed commitments overlap | Keep both known items visible and show conflict via the affected plan or normal conversation when user input is needed | Butler may propose options. Only explicit authorization changes a fixed commitment |

## Business rules

Use target local date, workdays/days off, routines, wake/sleep habits, hobbies, commitments, exceptions, prior source identities and explicit user changes. Keep the normal horizon to the upcoming day and prepare before waking when possible. Prefer planning and personalized Morning Brief in one processing call. Leave gaps when appropriate. Resolve flexible conflicts only within delegated authority and preserve fixed known commitments. Work sessions may split at the actual lunch break and remain independent if routine warrants it. Reconcile material edits without restaging the entire plan. Preserve cancellations, historic outcomes and explicit occurrence overrides through retries. Respect optional duration.

## Execution flows

1. Backend detects eligibility for upcoming local day and checks idempotent preparation identity.
2. Gather applicable context, plan snapshot and relevant independent commitments, including revisions and exclusions.
3. Propose changes and brief, validate allowed operations against current state, and apply valid independent changes. Leave conflicts for resolution.
4. Accept briefing only if consistent with accepted plan. A stale or partially rejected plan cannot produce misleading narration. Refresh affected content when material.
5. Publish changes for synchronization, future device schedules and advance preparation. Retry failures within the applicable window. Recovery plans remaining useful activities only and does not recreate cancelled occurrences.

## Information and state requirements

Account, target local date and zone, stable source occurrence identity, accepted event IDs/revisions, explicit overrides, cancellation/deletion markers and material briefing inputs. Planning state can distinguish due, processing, accepted, incomplete/retryable and expired for operational use. Store only what is needed for safe retry and reconciliation. Avoid a second authoritative copy of daily events.

## Edge cases and recovery

Two scheduler runs for the same date converge on the same accepted occurrences. A zone change re-evaluates future dates and delivery schedules without duplicating past events. A late outcome after UI edits is accepted only within its safe scope. Generate useful remaining activities when service returns midday, leaving expired slots and alerts alone. Tomorrow can be prepared even without today's Evening Summary or a user response.

## Acceptance scenarios

- **Given** a Tuesday day-off exception over a regular Tuesday workday, **When** Monday night planning runs, **Then** Tuesday follows the exception and the regular routine remains.
- **Given** two repeat triggers and an explicitly cancelled gym occurrence, **When** both finish, **Then** there is one plan per applicable occurrence and gym stays cancelled.
- **Given** the planner was unavailable until 14:00, **When** it recovers, **Then** useful remaining activities can appear without obsolete morning alerts.
- **Given** a conflict invalidates the generated briefing's meeting time, **When** the plan is accepted partially, **Then** inconsistent content is withheld and refreshed for the accepted plan.

## Implementation boundaries and verification

Backend owns nightly trigger and processing. The app observes/syncs accepted events and reconciles execution independent of planner readiness. Test duplicate scheduler triggers, time zones, cancellations, conflicts and stale plan revisions. Verify partial and empty plan states on Android. Initial onboarding plan timing, exact nightly/retry windows, and default lead/duration policy remain [open](README.md#open-product-decisions).

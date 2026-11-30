# Daily Planning

## Purpose

Organize and maintain the user's daily activities according to personal context, commitments and changing circumstances.

## 1. Initial Daily Plan

Butler prepares a daily plan using applicable:

- Personal preferences and routines.
- Workdays and days off.
- Fixed commitments.
- Time-bound recurring activities.
- Temporary circumstances and exceptions.

The plan should represent a realistic day rather than mechanically filling every available time slot.

Example daily plan:

| Time | Event |
|---|---|
| 06:00 | Morning Brief |
| 06:30 | Morning exercise |
| 07:00 | Have breakfast |
| 08:00 | Start working |
| 12:00 | Have lunch |
| 13:00 | Continue working |
| 18:00 | Buy groceries |
| 19:00 | Have dinner |
| 20:00 | Personal time |
| 22:00 | Evening Summary |

Morning Brief includes waking up, the configured morning experience and the daily briefing.

Activities depend on the user's actual routines and circumstances. The example is not a mandatory daily template.

## 2. Maintaining the Daily Plan

The initial daily plan is not immutable.

Both the user and Butler can add, edit, reschedule and cancel Daily Events.

Users can manage events directly or through natural interactions with Butler.

Butler can modify the plan based on user requests and decisions within its delegated authority.

Changes must affect the intended events without unnecessarily regenerating or replacing the entire plan.

Examples:

- Add grocery shopping after the initial plan has been generated.
- Reschedule an existing meeting and its associated reminder.
- Adjust remaining activities when the user requests a day off.

Changes must be reflected in subsequent planning, reminders and briefings.

Subsequent planning must preserve user adjustments and must not recreate cancelled Daily Events for the same day unless the user explicitly requests their restoration. This does not prevent generating applicable occurrences on later dates.

Distinguish changes to individual Daily Events from changes to their underlying personal context.

For example, given a five-day gym commitment:

- “Move today's gym session to 8 PM.” — Update today's Daily Event only.
- “Move all my gym sessions to 8 PM.” — Update the underlying context and affected events.

## 3. Scheduling

Butler distinguishes fixed commitments from flexible activities.

| Activity | Typical timing constraint |
|---|---|
| Meeting | Externally determined |
| Doctor's appointment | Externally determined |
| Grocery shopping | Flexible |
| Beach visit | Flexible |
| Exercise | Flexible unless explicitly constrained |

Flexibility depends on the user's actual intention and circumstances.

Respect explicitly specified times.

Obtain essential missing information for externally determined commitments.

Independently select suitable times for flexible activities using current time, availability, preferences and existing commitments.

## 4. Scheduling Conflicts

Detect conflicts before creating or modifying events.

Resolve flexible conflicts independently when a suitable alternative exists.

Do not silently move, cancel or replace existing commitments.

Example:

The user already has a meeting with John at 3 PM and requests another meeting with David at the same time.

Butler explains the conflict and requests an alternative time while preserving the existing meeting.

## 5. Event Reminders

Reminders belong to their associated events.

Events may have editable reminder settings indicating whether a reminder is required and how long before the event it should be delivered.

The reminder lead time is represented by `reminder_before_event`.

Butler determines appropriate reminder settings based on:

- The importance of being on time.
- Explicit user requests.
- Personal preferences and circumstances.
- The likelihood that the user may forget the activity.

Ordinary routine activities do not necessarily require reminders.

| Event | Reminder before event |
|---|---|
| Important meeting | 15 minutes |
| Buy groceries | 5 minutes |
| Have breakfast | None |
| Morning Brief | None |

The values are illustrative rather than mandatory defaults.

Reminder settings are visible and editable through the associated event's tags or details.

When an event is rescheduled or cancelled, its reminder must reflect the change.

### Example

User: “Remind me to go to the grocery store.”

Given suitable availability at 6 PM, Butler may create the grocery shopping event with the applicable default reminder lead time.

Butler: “Certainly, Sir. I've scheduled grocery shopping for 6 PM and will remind you five minutes beforehand.”

## 6. Special Events

Morning Brief and Evening Summary have their own execution behavior defined in their respective feature specifications.

Their scheduled execution does not inherently require an additional advance reminder.

## 7. Upcoming Events

### Purpose

Upcoming Events provide visibility into time-bound personal context that remains applicable beyond today.

They are displayed separately below Daily Events.

Upcoming Events represent existing personal context rather than independently managed events.

### Eligibility

An Upcoming Event must have an eligible time range extending beyond the current day. Evaluate eligibility and day boundaries using the user's local date.

| Context eligibility | Presentation |
|---|---|
| Starts in the future | Upcoming Event |
| Currently applicable and ends after today | Upcoming Event marked as Ongoing |
| Ends today | Not displayed as an Upcoming Event |
| Expired | Not displayed |
| Indefinite preference or ordinary routine | Not displayed |

Context that ends today remains applicable to today's planning even though it is no longer displayed as an Upcoming Event.

Not every Upcoming Event generates a corresponding Daily Event. Some context, such as days off, influences the composition of the daily plan instead.

### Lifecycle Examples

**Single-day activity**

The user says, “I'm going to the park tomorrow.”

- Today: Display as an Upcoming Event.
- Tomorrow: Generate the applicable Daily Event and stop displaying it as an Upcoming Event.
- After tomorrow: The underlying context becomes eligible for cleanup.

**Multi-day activity**

The user says, “I'm going to the gym at 7 PM for five days starting tomorrow.”

| Day | Daily Event | Upcoming Event |
|---|---|---|
| Today | None | Upcoming |
| Day 1 | Go to the gym | Ongoing |
| Day 2 | Go to the gym | Ongoing |
| Day 3 | Go to the gym | Ongoing |
| Day 4 | Go to the gym | Ongoing |
| Day 5 | Go to the gym | None |
| Day 6 | None | None |

The context remains applicable throughout Day 5 and becomes eligible for cleanup after its applicable period ends.

**Temporary circumstance**

The user says, “I'm taking five days off starting tomorrow.”

- Before the period: Display as an Upcoming Event.
- Days 1–4: Display as Ongoing and generate daily plans appropriate for days off.
- Day 5: Continue planning according to the day-off context without displaying it as an Upcoming Event.
- After the period: Resume applicable regular routines and clean up the expired context.

### Management

Changes to Upcoming Events modify their underlying personal context.

Changes to Daily Events modify the applicable day's plan unless the user intends to change the underlying preference, routine or commitment.

Changes to personal context must be considered when maintaining affected daily plans.

## 8. Automatic Planning and Recovery

Generate the upcoming day's plan automatically during the night using the user's local date and time. No manual Create Daily Plan button or confirmation is required. Prepare the plan before the applicable waking time where possible. The normal planning horizon is the next day, not all future occurrences.

Prefer generating the plan and personalized Morning Brief together. Only deliver content consistent with accepted plan changes. A repeated trigger must not duplicate events or overwrite explicit adjustments.

If preparation fails, retry while useful and recover the current day's remaining plan when processing becomes available. Do not deliver expired reminders or recreate cancelled events. If tomorrow's plan already exists, subsequent changes must maintain affected occurrences rather than regenerate the entire plan.

Preserve fixed commitments when conflicts cannot be resolved; expose the conflict and request a decision when necessary. Do not silently discard either known commitment.

## 9. Activity and Execution Outcomes

Distinguish the user's real-world activity from Butler's execution responsibility.

- Activity: planned, confirmed completed, cancelled, or outcome unknown after its scheduled opportunity. Explicit user reports may establish completion or non-completion.
- Execution: pending, successful, failed or skipped. An obsolete trigger does not change the current occurrence's outcome.

A successful reminder does not establish activity completion. Non-achievable special events track delivery outcome only, not user achievement. Ordinary activities without delivery requirements do not need a separate execution record merely to track the passage of time.

## 10. Reminder and Offline Behavior

Reminders deliver a notification; spoken delivery is optional according to applicable settings. Prepare spoken resources in advance where required. If speech is unavailable, deliver a timely notification when possible. Do not replay expired automatic reminders.

Existing Daily Events remain viewable and directly editable offline. Synchronize changes according to Personal Context data consistency requirements. AI planning requires connectivity to the processing service.

### Behavior examples

- Repeated nightly trigger: no duplicates and no restoration of cancelled occurrences.
- Reminder delivered: activity completion remains unknown unless confirmed.
- Device resumes after a missed reminder: do not deliver the expired reminder.
- Tomorrow's wake-up time changes after planning: update the affected event and preparation.

## Technical Design Decisions

- Exact nightly trigger and retry timing, activity duration defaults, reminder lead-time defaults, and execution eligibility windows must be specified during Technical Design before implementing affected behavior.

## Achievement and timeline rules

Classify events as achievable (exercise, work sessions, learning) or non-achievable (Morning Brief, Evening Summary). Duration is optional; split work into morning/afternoon where appropriate. Achievable status is unknown, completed or not completed, freely correctable; cancellation is separate. Preserve status on edits including rescheduling. Event blocks reference actual event IDs, reorder with schedule changes, disappear on deletion. One notification per event updates from advance reminder to completion prompt at known end; both buttons remain available. Use reusable templates and Butler-prepared title/description. No invented end for durationless events. See implementation/05_DAILY_EVENT_MANAGEMENT.md and 08_EVENT_EXECUTION.md.

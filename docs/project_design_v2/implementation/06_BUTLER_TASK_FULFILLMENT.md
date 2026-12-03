# 06 · Butler Task Fulfillment

## Objective and scope

After milestone 1 establishes personal understanding, let Talk and Text create, edit, reschedule, cancel and retrieve events, adjust remaining activities, and manage commitments. Requirements depend on [Natural Interaction](04_NATURAL_INTERACTION.md), [Personal Context](03_PERSONAL_CONTEXT.md), [Daily Events](05_DAILY_EVENT_MANAGEMENT.md), and deterministic [Data Management](../workflows/DATA_MANAGEMENT.md). Keep automatic planning and manual editing in their own flows.

## Detailed UI design

Use the [shared UI conventions](UI_DESIGN.md). The wireframes show the proposed screen treatment.

| Timeline location | Visible elements |
|---|---|
| User's normal text/transcript row | Original message with optional pending, retry or offline status owned by Natural Interaction |
| Next Butler block | Concise outcome first, then any unresolved question. For mixed results use separate lines in the same response, such as “I cancelled today's gym.” then “What time is the meeting?” |
| Existing event blocks | Project actual accepted event revision when the normal rules make it visible. Render inline completion actions only where eligible. No event editing, delete or reschedule controls here |
| Footer | Existing Talk/Text composer. User responds to clarifications as regular communication. Timestamp selection and scrolling use the shared timeline |

Show known event information in answer text, including time precision where relevant. Failed actions use user-facing language with a next action where helpful. No optimistic “Done” text before business acceptance.

### Shared conversation variant

Use the [conversation wireframes](04_NATURAL_INTERACTION.md#conversation-screen-wireframes). Only the pending/result body changes for task fulfillment.

~~~text
|    Cancel gym and add a meeting    |
|       (ordinary user message)      |
| I cancelled today's gym.           |
| What time is the meeting?          |
|                                    |
+------------------------------------+
|       [Talk]          [Text]       |
+------------------------------------+
~~~

The accepted cancellation changes the existing event projection once. The follow-up uses the same footer and carries context for the unresolved meeting only.

## Detailed user interaction

| User request | Immediate UI and processing | Result or recovery |
|---|---|---|
| “What do I have today?” | Show pending in conversation, fetch relevant accepted events in local-date order | Summarize schedule, saying when details are unknown. No mutation or new duplicate event blocks |
| “Remind me to shop at six today” | Interpret intended activity and reminder need. Resolve time against context and schedule | Create one achievable event with reminder fields. Reply with actual accepted time/lead. Ask about a missing essential detail only if it cannot reasonably be chosen |
| “Move today's gym to 8 PM” | Resolve one current event by ID and observed revision | Change that occurrence only. Preserve achievement and re-evaluate alarms. If two relevant gyms exist, ask which one |
| “All gym sessions at eight from now on” | Resolve commitment scope and affected in-scope occurrences | Update series context and applicable future plan, preserving unrelated and occurrence-specific overrides unless explicitly in scope |
| “Cancel gym and add a meeting with John” | Identify independent intents. The meeting needs an essential time | Cancel gym if accepted and ask only when the meeting is. A follow-up “3 PM” completes only the pending meeting intent |
| “I need the afternoon off” | Work within delegated scope and existing commitments | Adjust only eligible future flexible activities. Surface known fixed conflicts rather than silently cancel them |

## Business rules

One structured processing attempt per request as defined in Natural Interaction. Each proposed operation includes known target ID when updating, intended scope, expected revision, allowed fields, and any prerequisites. The backend alone assigns new persistent IDs and checks account, scope, time, conflict and business validity. A known fixed commitment is preserved on conflicting input unless changing it is explicitly authorized. A flexible activity may use a suitable slot. Exact timings and durations are optional where the user has not provided them. Distinguish answer, clarification, pending approval, accepted and failed work. The final response may acknowledge only accepted outcomes. Routine reminder wording is deterministic after the event exists; never promise delivery in this milestone.

## Execution flows

Use the shared [LangGraph Butler Processing workflow](../workflows/BUTLER_PROCESSING.md). A typed or spoken request has the same action permissions and writes through the same deterministic validation as direct edits.

Accept valid input → gather the complete accepted event snapshot, relevant context and observed revisions → interpret intents and dependencies → validate each operation → stop stale or cancelled uncommitted operations at commit boundary → apply independent valid operations and reconcile dependent groups → return actual changed records/outcomes → update shared projections. Context preparation does not invoke AI or execute mutations. It does not silently limit events to a fixed date window; provider capacity failures remain explicit.

An operation can depend on earlier event or context operation indexes. Consecutive event operations sharing a `coordination_group` are applied within a savepoint and validated against the proposed final schedules. The group is accepted only as a whole; unrelated intentions continue to receive independent outcomes. Non-contiguous groups are invalid. A stale event/context revision not present at the exact observed revision cannot be changed. Each persisted outcome is typed by `kind`, includes its `operation_index`, and has a stable operation ID scoped to the interaction attempt. Build truthful failure feedback without another AI call solely to rewrite a reply. A newer valid request never rolls back an already committed intent.

## Information and state requirements

Use request ID and attempt, target date and zone, accepted account data, operation identity, target record revision, add/update/reschedule/cancel/query purpose, scope and dependency links with a result per intention. An event operation identity is deterministically scoped to request, attempt, kind and proposal index and is returned with its `kind` and `operation_index`; a created event's persistent ID remains backend-assigned. A pending clarification retains enough context to link the follow-up to the intended action, without executing the previous successful actions again.

## Edge cases and recovery

Duplicate delivery returns persisted outcomes. On result loss look up the original request. A superseded or conflicting proposal is rejected at the mutation boundary without suppressing already accepted independent results. For ambiguous requests referring to deleted events, use the latest state and ask only as needed. Plans that become stale before commit are reconciled narrowly, never by replacing the whole day.

## Acceptance scenarios

- **Given** a 15:00 meeting with John, **When** asked to add a 15:00 meeting with David, **Then** John's meeting remains and Butler asks for an alternative.
- **Given** today's gym and no meeting time, **When** asked to cancel gym and add John's meeting, **Then** gym is cancelled once and Butler asks only for the time.
- **Given** AI read revision 4 and the user already accepted revision 5, **When** a stale move arrives, **Then** revision 5 remains and the reply describes the conflict rather than success.
- **Given** a query and no request to change anything, **When** Butler answers, **Then** it produces conversation text without altering the plan.

## Implementation boundaries and verification

Share the processing entry and deterministic validation with the first milestone. Provider-contract tests and deterministic business-rule tests do not establish real-model behavior; evaluate real-model task fulfillment separately with an authorized test credential. Verify ownership, partial success, clarification follow-up, stale revisions, coordinated scheduling, supersession races, and that accepted event changes appear in the shared timeline without restart. Reminder delivery, automatic execution and planning remain outside this milestone. Pending follow-up expiry and AI provider policy are [open](README.md#open-product-decisions).

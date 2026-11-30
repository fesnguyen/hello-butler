# 10 · Evening Summary

## Objective and scope

Reflect on the actual day, encourage the user and preview known tomorrow commitments near their applicable sleep time. Generate fresh content at eligible execution. [Daily Events](05_DAILY_EVENT_MANAGEMENT.md) owns activity outcomes, [Execution](08_EVENT_EXECUTION.md) owns delivery, and [Planning](07_AUTOMATIC_DAILY_PLANNING.md) proceeds independently.

## V1 behavior assessment

- V1 `EveningPreparationService.prepare` gathers current info, composes Good Night Summary, and calls next-day planning in the same operation. Keep the focus on pertinent current outcomes and known context. V2 separates their lifecycles and generates Evening Summary at eligible execution. [V1 planning/evening.py](../../../backend/app/application/planning/evening.py) · [V1 scheduler.py](../../../backend/app/application/planning/scheduler.py)
- Keep a readable summary detail and shared spoken delivery/preferences. V1's bundled opening is a behavior reference. It does not establish a V2 sequence or timing policy. [V1 BriefContentDialog](../../../client/app/src/main/java/com/hellobutler/app/ui/main/EventComponents.kt) · [V1 AudioWorkflow.kt](../../../client/app/src/main/java/com/hellobutler/app/execution/audio/AudioWorkflow.kt)

## Detailed UI design

Use the [shared UI conventions](UI_DESIGN.md). The wireframes show the proposed screen treatment.

| Position | Eligible/ready | Pending or unavailable |
|---|---|---|
| Daily Events row | Time, **Evening Summary**, delivery status and detail entry | “Scheduled”, “Preparing”, or truthful unavailable status based on actual state |
| Conversation event block | Compact **Evening Summary** with available canonical text, View and eligible Listen | One block at the approved visibility point. While generating, short progress. If offline: “Your personalized summary is unavailable right now.” No success claim or achievement controls |
| Summary review | Back, title/date, scrollable text, manual Listen/Stop | Text available independently of sound. Retry on an explicitly requested attempt only when eligible under manual policy |
| Android notification | One relevant event identity with short preview and tap to current content | Timely generic bedtime message if personalization unavailable and notification permitted. After expiration no late automatic summary |

Use ordinary text wrapping, accessible pending speech state, no repeated avatars or timestamp rows, and no heading or card growth solely from notification history. Natural follow-up uses Talk/Text in the usual composer.

### Summary wireframes

~~~text
Timeline excerpt                      Read-only review
+---------------------------------+    +---------------------------------+
| Evening Summary                 |    | [Back] Evening Summary          |
| You completed English practice. |    | Monday, 30 November             |
| Tomorrow: 09:00 meeting.        |    +---------------------------------+
| [View]                [Listen]  |    | You completed English practice. |
+---------------------------------+    | Tomorrow, you have a meeting at |
                                       | nine. Get some rest tonight.    |
                                       |                         scroll  |
                                       +---------------------------------+
                                       | [Stop]  Playing                 |
                                       +---------------------------------+
~~~

~~~text
Offline or unavailable                Android notification fallback
+--------------------------------+    +--------------------------------+
| Evening Summary                |    | Hello Butler                   |
| Personalized summary           |    | Evening Summary                |
| unavailable right now.         |    | It is approaching bedtime.     |
+--------------------------------+    +--------------------------------+
~~~

During eligible generation, show **Preparing summary…** at the event position. Read-only review uses the same Listen/Stop footer as [Morning Brief](09_MORNING_BRIEF.md#briefing-and-administrator-wireframes). Opening the notification does not start playback. Offer retry/late generation only if the policy is approved, and keep future planning independent.

## Detailed user interaction

| Action or trigger | Feedback and processing | Result/recovery |
|---|---|---|
| Eligible evening trigger | Load current local-date outcomes and known tomorrow commitments. Generate the summary through eligible backend processing | Publish valid text, then attempt sound only if eligible. A network or generation failure uses timely generic fallback |
| Open event or notification | Show available canonical summary or unavailable detail | This read-only action does not play sound or mutate any event |
| Tap Listen/Stop | Play available current content explicitly using shared audio | Preserve original delivery outcome. If audio fails, retain text and meaningful failure |
| Reply to a question in the summary | Enter ordinary Talk/Text interaction with relevant context | Save any accepted corrections through normal workflow. Planning continues with or without response |
| Change bedtime before execution | Update context, reconcile current event schedule | Withdraw obsolete trigger. If an in-flight result becomes stale, consider only an eligible current attempt and no obsolete delivery |

## Business rules

Compute effective timing from applicable sleeping context. Use **Completed**, **Not completed**, and **Unknown** faithfully, and treat cancellation separately. No inference from schedule or successful delivery. Include meaningful observations, considerate encouragement, bedtime guidance and known relevant tomorrow commitments. Avoid mechanically reciting the whole day. Do not auto-reschedule unfinished work from summary alone. Latest accepted explicit corrections matter when generating fresh content. Evening Summary is non-achievable, requires connectivity for fresh generation, and does not gate the nightly plan.

## Execution flows

At a current eligible trigger → claim execution → read applicable authenticated account and known outcomes at execution time → compose text → check current scope, revision and eligibility before delivery → publish canonical content and optional sound → record what actually happened. Offline or out-of-policy return publishes no fabricated personalized content. A timely generic fallback has its own actual output result.

## Information and state requirements

Event ID, local summary date, schedule revision, execution identity, input snapshot of known achievement values by event ID, relevant tomorrow context, generated text/revision when accepted, actual generation and delivery status and optional prepared audio. Distinguish pending content, usable content, unavailable content, and skipped delivery.

## Edge cases and recovery

Known Not completed is a fact the summary may gently acknowledge. Unknown may be omitted or acknowledged as unknown. If the user corrects data while generating, reject or qualify inaccurate text before delivery within the eligible window. A summary missing after expiry stays non-delivered and is never automatically sent on reconnect. Duplicated trigger or push does not create another block. Historical review uses available accepted content under the product's freshness/retention policy.

## Acceptance scenarios

- **Given** exercise was reminded and status Unknown, **When** generation runs, **Then** it never claims the user exercised.
- **Given** no network at eligible evening time, **When** execution is attempted, **Then** the user gets a permitted generic fallback and no fabricated summary. Reconnect after expiration emits no automatic summary.
- **Given** an ignored question about tomorrow, **When** nightly planning is due, **Then** planning proceeds with known context.
- **Given** tomorrow's wake time is changed after summary, **When** the night plan runs, **Then** latest accepted wake context is used.

## Implementation boundaries and verification

Backend creates fresh content using the shared processing entry. Android owns current trigger validation, authorized delivery and presentation. Test unknown versus explicit non-completion, missing connectivity, concurrent correction, obsolete trigger, and no dependency on response. Verify live generation, fallback, permissions and manual listening on Android. Bedtime offset, eligible window and manual generation after a missed summary are [open](README.md#open-product-decisions).

# Daily Event Execution Workflow

## Purpose

Prepare and carry out scheduled Butler responsibilities through a common execution flow. Event requirements determine behavior; event types do not require separate execution engines.

Related requirements: ../features/DAILY_PLANNING.md, ../features/MORNING_BRIEF.md, ../features/EVENING_SUMMARY.md.

## 1. Preparation

When accepted event information changes:

1. Determine required execution occurrences (event time, reminder time, or neither), delivery preferences and resource needs.
2. Maintain future execution schedules independently of resource readiness. Invalidate obsolete triggers when rescheduled or cancelled.
3. Prepare required resources in advance where offline delivery is required. Reuse valid resources; request Butler Processing only when content generation or refresh is necessary.
4. Make prepared resources available locally where required. Do not claim readiness before resources are available.

## 2. Scheduled execution

1. Retrieve latest available accepted event information using its identity and intended execution occurrence.
2. Validate eligibility: event exists, is not cancelled, trigger matches current schedule, occurrence has not already executed, and delivery remains timely. Obsolete triggers stop without changing current occurrence outcome.
3. Determine required behavior from event requirements and applicable preferences. An ordinary activity may require no delivery; reminders may require notification and optional speech; special events have configured behavior.
4. Evaluate device conditions and resource availability. Use valid prepared content or invoke Butler Processing for fresh Evening Summary. Apply feature-specific fallbacks when necessary.
5. Perform required actions. Morning Brief executes the administrator-configurable ordered sequence, including supported speech, music, guidance, waiting periods and personalized briefing. Do not hardcode the illustrative sequence.
6. Record actual outcome (successful, failed, skipped or partial details). Do not equate reminder delivery with real-world activity completion. Non-achievable delivery events track delivery outcome only.

## 3. Recovery and explicit replay

On recovery, reconcile future schedules and eligible pending occurrences. Do not automatically replay expired reminders, summaries or morning experiences. Do not restart interrupted experiences automatically. Avoid duplicate automatic execution.

Viewing Morning Brief text does not start playback. Explicit replay of supported available content is separate from the original automatic occurrence and must not reset its outcome.

## 4. Scenarios

| Given / When | Then |
|---|---|
| Notification-only reminder becomes due | Notify without generating audio |
| Prepared spoken reminder becomes due offline | Use available valid audio and applicable notification |
| Morning Brief becomes due offline | Execute valid locally prepared sequence |
| Personalized morning content unavailable | Provide available wake-up assistance and truthful fallback; record partial outcome |
| Evening Summary becomes due online | Generate fresh content and deliver it |
| Evening Summary cannot generate offline | Provide timely generic notification if possible; record unavailable personalized delivery |
| Event moves from 3 PM to 5 PM | Reject old trigger and maintain new schedule |
| Cancelled or duplicate trigger arrives | Do not repeat delivery |
| Device recovers after expiration | Skip missed automatic delivery |
| Reminder succeeds | Do not infer activity completion |
| User views or explicitly replays briefing | Viewing does not play; replay does not repeat automatic execution |

## 5. Technical Design boundaries

Define execution identity, eligibility windows, concurrency, interruption handling, scheduling, local resource preparation, audio and notification capabilities, sequence configuration and outcome persistence. Use suitable existing behavior as reference; V2 implementation is fresh.

## Achievement confirmation

For achievable events with known end, schedule completion prompt independently of advance reminder. Update the same notification and event block, removing obsolete opening content. Use reusable text with prepared title/description. Both completion choices remain reversible; heart/thumbs-up only on user selection, not restore. Non-achievable events track delivery only. Do not invent end time or replay expired alerts. No-duration confirmation and first visibility remain open.

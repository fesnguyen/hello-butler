# 08 · Event Execution

## Objective and scope

Deliver eligible reminders, completion prompts and briefing assistance through one event execution flow. Schedule independently of audio readiness. Record actual delivery outcomes. Depends on [Daily Events](05_DAILY_EVENT_MANAGEMENT.md) for event truth, [Settings](02_USER_SETTINGS.md) for speech preferences, and [Morning Brief](09_MORNING_BRIEF.md)/[Evening Summary](10_EVENING_SUMMARY.md) for content rules.

## Detailed UI design

Use the [shared UI conventions](UI_DESIGN.md). The wireframes show the proposed screen treatment.

| Surface | Advance/start phase | Completion phase | Selected or unavailable |
|---|---|---|---|
| Conversation block | Compact title and reminder text, left aligned under Butler content | Replace body in place with “Have you finished your morning exercise?” and inline **Completed** / **Not completed** | Both actions remain available. Show a check and selected semantics for the current value. Timestamp overlay follows [Natural Interaction](04_NATURAL_INTERACTION.md) |
| Android notification | One identity for the event, title, short phase text, eligible Listen action and primary tap to app | Update the same identity, drop obsolete opening text, show completion actions and safe deep link | Respect OS permissions and channels. Never retain both phase notifications. When actions are unavailable on a launcher/device, primary tap opens the current event context |
| Audio playback | Compact current state and Stop where applicable | No requirement to play a fresh sound on phase change before policy approval | Distinguish Preparing, Playing, Stopped and Unavailable. Add audible output only when eligible |

Animation is lightweight and does not reflow the event block. A successful user change to Completed plays a brief flying heart; a change to Not completed plays a brief large thumbs-up. With reduced motion use static equivalent feedback. Record/consume animation effects only for a deliberate local user action. An action from the Android notification outside a visible app updates its selected state there, without a delayed animation on app launch.

### Morning exercise phase wireframes

The outer conversation uses the [shared conversation layout](04_NATURAL_INTERACTION.md#conversation-screen-wireframes). Each panel below occupies the same event identity. Shapes indicate local controls, not exact pixel size.

~~~text
Opening reminder                      Confirmation with unknown achievement
+--------------------------------+    +--------------------------------+
| Morning exercise               |    | Have you finished your         |
| Begins in five minutes.        |    | morning exercise?              |
|                                |    | [Completed]  [Not completed]   |
+--------------------------------+    +--------------------------------+

Completed selected                    Corrected to Not completed
         heart rises once                   large thumbs-up once
+--------------------------------+    +--------------------------------+
| Have you finished your         |    | Have you finished your         |
| morning exercise?              |    | morning exercise?              |
| [✓ Completed] [Not completed]  |    | [Completed] [✓ Not completed]  |
+--------------------------------+    +--------------------------------+
~~~

The animation is an overlay beside the tapped control and does not add a row or persist. A correction in either direction plays the effect for the newly accepted selection. A device with reduced motion shows static feedback. Restart shows selected state with no effect.

~~~text
Android notification drawer            The same notification at next phase
+--------------------------------+    +--------------------------------+
| Hello Butler                   |    | Hello Butler                   |
| Morning exercise               |    | Morning exercise               |
| Begins in five minutes.        |    | Have you finished?             |
| [Listen if eligible]           |    | [Completed]  [Not completed]   |
+--------------------------------+    +--------------------------------+
~~~

The notification update replaces the opening body under the same event identity. Notify, sound and available actions depend on the device and approved phase policy. Returning to the app shows the current event without replaying the notification or confirmation effect.

## Detailed user interaction

| Action or trigger | Immediate feedback and processing | Result / recovery |
|---|---|---|
| Due advance reminder at 06:25 for 06:30 exercise | Validate current schedule, claim eligible phase, update event block and notification. Check settings before attempting sound | Show deterministic “Morning exercise begins in five minutes.” Offline valid prepared audio can play. Text notification remains useful if speech fails |
| Known end 06:45 arrives | Claim eligible completion phase independently of advance delivery. Update same event block/notification | Show compact completion question. No duplicate conversation message or opening card. When achievement was already recorded, preserve it and avoid prompting again |
| Tap Completed or Not completed | Persist shared event change and update selection. Animate only on an actual successful local change | Reflect corrected status on all surfaces and sync if offline. Same selection is idempotent. Validation conflicts surface without losing local intent |
| Tap Listen or Stop | Use shared playback eligibility and visible status. Stop releases focus and ends the active audio | Manual playback stays independent of automatic records and timers. A stale/deleted event action is harmless. Failed audio leaves available text |
| Tap a notification body | Resolve current account/event and open current relevant surface | If missing, show a neutral “Event unavailable” state within Daily Events or conversation. No stale action recreates it |

## Business rules

Claim an automatic phase only when actionable, current and timely. Scheduling identity includes event ID, phase and current trigger/revision, while the notification and projected block remain keyed by event identity. Reusable templates handle zero lead (“begins now”), known lead (localized numbers/time units), and completion. Use neutral formatting for titles that do not grammatically fit “your …”. No AI is called for routine wording. If no audio is requested, do not prepare it. Optional speech respects settings, focus, route and platform limits. Never infer achievement from any output, and never submit achievement for non-achievable events. Suppress expired or interrupted automatic work and do not let synchronized reconciliation replay it.

## Execution flows

1. On accepted or durable local event change, reconcile timers now and enqueue eligible resource preparation separately. Use current policy and validated content revisions.
2. Resolve a trigger against current account, event, phase, schedule and lifecycle. Reject stale, cancelled, finished or duplicate work. Claim occurrence durably.
3. Evaluate settings, notification permission, focus, route, offline files and eligibility. Deliver text/notification/speech/sequence as applicable. Evening content generation has its own freshness rules.
4. Record actual outputs as occurred. Schedule completion phase from known end independent of opening success. Revalidate continuations and stale intents before effects.
5. On recovery reconcile future eligible work and stop expired or ambiguous interrupted playback. Leave manual replay available when policy and content permit.

```mermaid
flowchart TD
    Trigger[Event phase trigger] --> Current{Current and eligible?}
    Current -->|No| Ignore[Ignore obsolete trigger]
    Current -->|Yes| Claim[Claim phase]
    Claim --> Choice{Speech eligible and ready?}
    Choice -->|Yes| Audio[Attempt permitted audio and notification]
    Choice -->|No| Text[Offer permitted text or manual replay]
    Audio --> Record[Record actual outcome]
    Text --> Record
```

Special-event content and any safe fallback depend on the associated feature. A failed claim ends a duplicate attempt before side effects.

### Android playback and scheduling

Use one audible playback owner. Request audio focus with `USAGE_ASSISTANT` for normal Butler speech, apply device-local playback gain, and stop on cancellation or focus loss. Recheck account, phase and content before playback and between sequence segments. Release focus, close media handles and clean up stale resources on every exit. Use a media playback foreground service when required and start it only when platform eligibility allows; use an eligible notification or user-initiated action when automatic playback is blocked. See [Android audio focus](https://developer.android.com/media/optimize/audio-focus) and [foreground service types](https://developer.android.com/develop/background-work/services/fgs/service-types).

Schedule future phases even when audio is pending. Prepare background resources in durable account-scoped storage, publish readiness only after content, policy and integrity checks, and reuse assets with the same valid content/sequence revision. A reschedule retires obsolete triggers. Content changes, cancellation or logout invalidate resources that no longer match. Prepared resources can play offline. Personalized speech is generated remotely for eligible briefing content after its provider policy is approved. Approved assets can cover deterministic reminder speech where applicable. If no eligible asset exists, show a timely notification when possible. Any additional dynamic reminder narration requires an approved source and scope.

Use exact alarms only for eligible time-sensitive delivery and account for Android’s special access checks. On boot, time or timezone changes and relevant access changes, rebuild only future eligible schedules from accepted local state, validate generation and trigger revisions, and preserve claims and outcomes. Do not restart interrupted audio automatically. See [Android alarm scheduling](https://developer.android.com/develop/background-work/services/alarms/schedule).

## Information and state requirements

Event/phase/trigger identifiers and revision, effective content identity, prepared file readiness/integrity, delivery status and modality results (pending, delivered, partial, failed, skipped), optional session and sequence checkpoint, same logical notification identity. Actual user achievement remains an event field. Device-local execution state synchronizes aggregate outcomes as required.

## Edge cases and recovery

When exact-alarm access is unavailable, use only approved best-effort mechanisms and show relevant permission status without promising exact delivery. If notifications are blocked, keep applicable in-app text/controls and record the inaccessible modality. If the app is killed after claiming work and audible delivery is ambiguous, do not restart the same audible segment. Retain future eligible timers and safe pending continuations under approved policy. Change/cancel/delete removes old timers, withdrawn notifications and incompatible prepared audio. Timing-only edits reuse audio only when still valid for current text. After reboot or permission restoration reconcile future work. An expired phase can advance local presentation without emitting an expired alert. Stale completion action checks event identity, account, and phase eligibility. Durationless completion requires approval before scheduling it.

## Acceptance scenarios

- **Given** 06:30–06:45 exercise with five-minute lead, **When** 06:25 and 06:45 occur, **Then** the same event identity changes from reminder to completion and only the latest notification remains.
- **Given** Not completed was chosen, **When** the user chooses Completed on the same block, **Then** all surfaces use Completed and one heart appears. Restart restores state without animation.
- **Given** a pending 15:00 alarm after a move to 17:00, **When** it fires, **Then** no notification, audio or delivery outcome changes for the current schedule.
- **Given** a notification is eligible but audio readiness failed, **When** due, **Then** deliver permitted text and record actual output without inventing achievement.

## Implementation boundaries and verification

Use one execution orchestration path with phase-specific delivery decisions. Test idempotent claims, stale alarms, startup recovery, asset revisions and completion transitions. Verify physical Android permission, audio focus, Assistant/private route, offline playback, Stop, notification replacement and correction. The exact alert behavior at phase transition, eligibility windows and multi-device ownership are [open](README.md#open-product-decisions).

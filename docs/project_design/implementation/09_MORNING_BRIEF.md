# 09 · Morning Brief

## Objective and scope

Wake the user at their applicable local waking time, ease them into the day and deliver a personalized briefing through a configurable sequence. Prepare valid resources for offline delivery. Own morning content, review and configuration requirements. [Planning](07_AUTOMATIC_DAILY_PLANNING.md) supplies accepted plan information. [Execution](08_EVENT_EXECUTION.md) owns timings, claims and playback mechanisms. [Settings](02_USER_SETTINGS.md) owns delivery preferences.

## V1 behavior assessment

- V1 defines bundled openings, warm-up groups, wait and personalized speech in build-time `AudioWorkflows`. Retain useful assets and sequential, focus-aware playback, but express V2 as validated administrator configuration. The example delay remains illustrative. [V1 AudioWorkflow.kt](../../../client/app/src/main/java/com/hellobutler/app/execution/audio/AudioWorkflow.kt) · [V1 AudioSequence.kt](../../../client/app/src/main/java/com/hellobutler/app/execution/audio/AudioSequence.kt) · [V1 workflow reference](../../project_source_of_truth/client/AUDIO_WORKFLOWS.md)
- Retain separately readable text and planned local speech preparation. V2 replay plays the personalized content only. [V1 BriefContentDialog](../../../client/app/src/main/java/com/hellobutler/app/ui/main/EventComponents.kt) · [V1 EventSpeechPlayback.kt](../../../client/app/src/main/java/com/hellobutler/app/execution/audio/EventSpeechPlayback.kt)

## Detailed UI design

Use the [shared UI conventions](UI_DESIGN.md). The wireframes show the proposed screen treatment.

| Surface | Header | Content | Actions and states |
|---|---|---|---|
| Conversation | Left-aligned compact **Morning Brief** event block | Before delivery show relevant schedule/status when eligible for projection. Afterward show canonical text or truthful available/unavailable state for the same event | **View** when content exists and **Listen** for personalized replay when eligible. No achievement actions |
| Daily Event detail → View briefing | Back, **Morning Brief**, local date | Scrollable canonical text with proper text-size scaling. If unavailable, show “Personalized briefing unavailable” and current delivery state where useful | **Listen** or **Stop**, with Preparing and Unavailable feedback. Back closes review without starting audio |
| Active delivery / notification | **Morning Brief** title | Brief status or text fallback, such as “Wake-up assistance delivered. Your personalized briefing was unavailable.” only when true | Stop for active or waiting eligible work. Opening notification presents review, never auto-starts it |
| Administrator configuration | **Morning sequence**, active revision | Ordered rows labeled by operation, resource and wait when applicable. Select a row to edit its permitted fields. Move up/down controls support keyboard; validated errors appear on the affected row | Add step and Remove in draft, **Validate** and **Activate** in footer. Show Draft, Invalid, Activating and Active states. Failed activation preserves the existing active sequence |

A missing resource disables activation, not access to the existing active configuration. The operator surface describes behavior independent of its implementation location. Compact displays wrap labels and keep the primary controls reachable without horizontal scrolling.

### Briefing and administrator wireframes

~~~text
Timeline excerpt                      Read-only review
+--------------------------------+    +--------------------------------+
| Morning Brief                  |    | [Back] Morning Brief           |
| You have a meeting at 09:00.   |    | Monday, 30 November            |
| [View]                [Listen] |    +--------------------------------+
+--------------------------------+    | Good morning. Your meeting is  |
                                      | at nine. After work…           |
                                      |                     scroll     |
                                      +--------------------------------+
                                      | [Listen]                       |
                                      +--------------------------------+
~~~

Viewing leaves audio idle. A manual request changes Listen to **Preparing · Cancel**, then **Stop** during playback. If speech alone is unavailable, keep the text and report “Audio unavailable” by the footer. If personalized content is missing, show “Personalized briefing unavailable” in the body and no playback affordance for the missing content. Wake-up assistance may still have been delivered.

~~~text
+----------------------------------------------+
| [Back] Morning sequence    Active: rev 12    |
+----------------------------------------------+
| Draft                                        |
| 1  Greeting    Morning welcome     [↑][↓]    |
| 2  Music       Morning playlist    [↑][↓]    |
| 3  Wait        2 minutes           [↑][↓]    |
| 4  Guidance    [Select resource]   [↑][↓]    |
|    Resource required                         |
| 5  Personalized briefing           [↑][↓]    |
| [+ Add step]                                 |
+----------------------------------------------+
| [Validate]                    [Activate off] |
+----------------------------------------------+
~~~

The sequence above is illustrative. Selecting a row opens only valid fields for that step and a Remove action. Scroll steps while keeping the header and footer visible. Activate is disabled for an invalid draft. Successful activation publishes the validated revision and leaves device preparation to Event Execution.

## Detailed user interaction

| Action or trigger | Feedback and processing | Result and recovery |
|---|---|---|
| User changes usual wake time or tomorrow's exception | Update Personal Context. Reconcile affected event and invalidate old trigger | Valid audio can be reused if the text, config and attached resources still apply. Inaccurate content is refreshed or withheld |
| Eligible waking trigger occurs | Claim event, select validated current sequence and check local resources/settings | Play ordered allowed steps and valid personalized content offline if prepared. If some content is missing, deliver safe available steps and record partial or unavailable delivery |
| Open text or tap notification | Open read-only content, return to previous view via Back | No playback starts. Briefing text remains accessible even when sound is off |
| Tap Listen then Stop | Explicitly start personalized playback if eligible. Keep text visible while preparing or speaking | Stop ends playback without replaying openings or changing original delivery outcome |
| Administrator validates and activates a draft | Validate order, allowed operation and referenced resources. Show errors per row or confirm new revision | Devices prepare the accepted revision. An unauthorized or invalid draft leaves the active configuration intact |

## Business rules

Use the applicable wake schedule with temporary exception precedence. Sequence is ordered and administrator-controlled, including welcome, music, guidance, waiting and personalized narration as permitted. Use only typed bounded operations and approved resources. Avoid hardcoded universal timing. Briefing describes the accepted plan, meaningful commitments, circumstances, reminders and considerate advice without reading every event. Render only content valid for the accepted plan. V2 keeps wake-up assistance useful when personalization is missing, records actual delivery, and never invents delivered content. An expired or interrupted automatic sequence does not restart. The morning event is non-achievable.

## Execution flows

Nightly planning or material refresh → validate accepted plan and briefing revision → synchronize event, sequence and content → schedule independently and prepare relevant assets → validate event and resources at wake time and before continuations → execute allowed steps or truthful partial fallback → store actual outcome. Manual review and replay use available canonical content independently of the due sequence.

## Information and state requirements

Event ID and local date, wake schedule and revision, accepted text/content revision, relevant plan inputs, ordered sequence and active revision, resource identities, readiness, execution checkpoint, final delivery and partial details. Draft activation status is independent of device readiness. Personalized audio is compatible only with applicable text and audio-policy revision.

## Edge cases and recovery

An outdated alarm after wake-time move is a no-op. A material agenda change can invalidate narration even when wake time is unchanged. Missing asset or offline voice must not trigger inaccurate speech. Recover an eligible waiting segment only where approved policy permits, and never repeat an interrupted audible segment. Explicit Listen is safe if the earlier delivery failed and compatible content is now available.

## Acceptance scenarios

- **Given** valid local morning resources, **When** the phone loses network before waking, **Then** the eligible sequence and personalized text/audio still work offline.
- **Given** the personalized audio is unavailable and valid wake-up assets exist, **When** the event runs, **Then** available steps run, actual partial status is visible and no stale narration plays.
- **Given** review is open, **When** the user taps Listen, **Then** only personalized content replays and automatic state remains unchanged.
- **Given** an administrator drafts an unknown resource, **When** Validate or Activate is attempted, **Then** the row shows an error and the running revision stays unchanged.

## Implementation boundaries and verification

Backend validates administrator access/configuration and accepts personalized content. Android prepares local assets, validates sequence/revision and runs the shared player. Test invalid drafts, content refresh, stale revision, interrupted playback and offline fallback. Verify review, explicit replay, locking and saved sequence on a device. Supported formats, rollout/fallback and timing policies are [open](README.md#open-product-decisions).

# 03 · Natural Interaction

## Objective and scope

Provide one compact chronological conversation for typed messages, faithful transcriptions, Butler answers and questions, proactive content, reminders, achievement confirmation and both briefings. The only natural interaction controls are **Talk** and **Text**. This first milestone lets Butler understand the user and learn context. [Task Fulfillment](06_BUTLER_TASK_FULFILLMENT.md) adds event operations through the same entry point. [Daily Event Management](05_DAILY_EVENT_MANAGEMENT.md) owns direct editing.

## V1 behavior assessment

- Keep V1's press/release capture, visible recording feedback, listen cue, short/silent capture guard and explicit cancellation. Keep the widget's accessible tap-to-start route. Adapt V1's overlay into the primary conversation and remove the separate Order control. [V1 MainScreen.startCapture/finishCapture/cancelCapture](../../../client/app/src/main/java/com/hellobutler/app/ui/main/MainScreen.kt) · [V1 ButlerControlBar](../../../client/app/src/main/java/com/hellobutler/app/ui/main/ButlerControls.kt)
- Keep pending indicators and text-first rendering independent of audio download. Replace the three-mode input contract with one purpose and two media types. Consult request supersession boundaries and durable request handling. [V1 ButlerRepository](../../../client/app/src/main/java/com/hellobutler/app/data/repository/ButlerRepository.kt) · [V1 requests.py](../../../backend/app/application/butler/requests.py)

## Detailed UI design

| Position | Default | Selected block / active action |
|---|---|---|
| Top app bar | Hello Butler · Quick Note, Daily Events and Settings actions | Header stays stable while conversation scrolls |
| Timeline upper/middle | Left Butler bubbles and event blocks, right user bubbles. Compact wrapping text; no repeated avatars, sender labels or always-visible time | A timestamp appears immediately above the selected item as an overlay in the viewport. The row keeps its original size and neighbors keep their positions |
| Timeline tail | Latest entries, with pending/failed state beside its own message | New entries follow when already near bottom. Preserve the reading position while viewing older messages, and offer a way to jump to the latest |
| Footer | **Talk** and **Text** above the navigation inset | Talk swaps to Listening and Cancel feedback. Text opens an inline keyboard-aware composer with draft, Send and Cancel. Keep the timeline visible |

Tapping non-control content selects the item, tapping again clears it, and another block replaces the selection. A control inside a block performs its own action. If text view is at the top edge, render the timestamp in the overlay layer over the nearest available inset without moving the list. Layer the selected timestamp without shifting rows; clamp it to the visible timeline edge if necessary. Preserve text hierarchy at large font sizes; wrap action labels or flow to another line. Expose sender, time, pending state and event actions in accessibility semantics even when visually compact. Pulling up the keyboard keeps the focused composer and Send visible. Empty history shows one brief invitation to Talk or Text.

### Timeline wireframe

| Band | Default layout | With Morning exercise selected |
|---|---|---|
| App bar | **Hello Butler** · Quick Note · Daily Events · Settings | Same |
| User message row | ← empty space · **Do I have time to exercise?** → | Same row |
| Butler response row | ← **Yes, the morning looks clear.** · empty space → | Same row |
| Event row | ← **Morning exercise** · Begins in five minutes. | Same row and height. Overlay **06:25** above its leading edge; no list row is inserted |
| Composer | **Talk** · **Text** | Same |

## Detailed user interaction

| Initial state and action | Feedback and processing | Outcome and recovery |
|---|---|---|
| Tap Text, type, then Send | Keep draft until it is durably accepted locally. Blank input disables Send. Render the typed text and pending state immediately | Place the actual reply in the same timeline. Back or Cancel closes the composer without submitting. If the draft has text, allow returning to it in the same session |
| Hold Talk, speak, release | On actual recording start show mic feedback and play listening cue. Validate capture before creating or superseding a request | Send eligible audio and render faithful transcript when received. A quick release or silent clip returns idle without an error bubble. Cancel, sliding outside the active gesture, leaving the recording context or permission failure discards the clip and sends nothing |
| Use accessible tap or widget Talk | Open the same conversation capture after permission, with visible Stop/send and Cancel controls | No background-only recorder. A denied prompt leaves Text available and explains how to enable the mic |
| Submit valid input while previous online work is pending | Mark older unfinished request superseded, queue cancellation, show latest as pending | Discard obsolete progress and stop uncommitted work. If older work already committed, reflect accepted changes and its actual persisted outcome rather than undoing it |
| Submit offline | Save one eligible request and show **Waiting for connection** | Disable additional submissions while it remains unresolved. Reconnect resumes the same request ID. Terminal success, failure or permitted cancellation restores controls |
| Tap a block, or tap Listen/Stop | Select block without layout changes, or explicitly hand off to shared playback | Text stays visible when speech is pending, off or unavailable. Explicit Listen remains separate from selecting a timestamp |

## Business rules

Both media types have the same intent capabilities. Use relevant known context and recent conversation before asking one targeted clarification. Reply neutrally if preferred address is unknown. Validate empty/invalid input before supersession. Use one AI invocation per natural interaction attempt including transcription; local speech presence checks establish eligibility and do not replace the faithful transcript. Store original typed text or faithful transcript plus actual delivered response. Ordinary answers create no mutations. Independent intents may succeed while dependent operations wait. Supersession never cancels scheduled assistance or reverses committed mutations.

## Execution flows

1. Accept eligible text/audio and persist its request ID and canonical input reference. Supersede older unfinished natural requests only after validation.
2. Backend gathers relevant account-scoped context and record revisions. Run one processing attempt and obtain transcript when applicable, decisions and provisional response.
3. Apply accepted actions via [Context](04_PERSONAL_CONTEXT.md) or [Task Fulfillment](06_BUTLER_TASK_FULFILLMENT.md), checking cancellation and revisions at the mutation boundary.
4. Persist actual outcomes and canonical reply. Reconcile the timeline by ID through retry, restart or any delivery channel. Speech may prepare independently without blocking the reply.

## Information and state requirements

Conversation entry ID, account, author/kind, canonical text, timestamp and request ID when applicable. Requests retain media kind, attempt, eligible input, pending/accepted/processing/resolved/failed/superseded state and actual outcomes. Event blocks are projections by Daily Event ID, never copied editable events. Generated content references its intended event; a single event should not appear twice because its personalized text is available both through scheduling and conversation.

## Edge cases and recovery

Empty audio detected during local validation must not cancel an active request. A stale result cannot overwrite the new pending interaction. Upload/result loss is reconciled by original request ID before retrying. Retrying an ambiguous result queries or resends the same identity safely; a new attempt after definitive failure still respects accepted operations. Restart preserves unresolved offline state. User scrolling survives incoming updates. A deleted event disappears and clears its selected timestamp.

## Acceptance scenarios

- **Given** no known work hours, **When** the user says “I work from home Monday to Friday,” **Then** Butler remembers the workdays and asks only for missing relevant hours. “Nine to six, lunch around noon” enriches the existing understanding.
- **Given** one valid request running, **When** a silent Talk clip is released, **Then** no duplicate entry or cancellation occurs.
- **Given** a voice request goes offline after local acceptance, **When** the user reopens the app, **Then** the single queued submission remains visible and resumes under the same ID.
- **Given** an event block at 06:25, **When** it is selected, **Then** its timestamp appears above the block with identical row heights and no popup.

## Implementation boundaries and verification

Client owns lifecycle, permissions, pending display and playback controls. Backend owns interpretation, request deduplication and cancellation safety. Test validation-before-supersession, replay of accepted request IDs, faithful transcription and independent intents. On Android verify hold/release, tap/cancel, inline composer, no-reflow timestamp and accessibility. Event visibility and ordering anchor remain [open](README.md#open-product-decisions).

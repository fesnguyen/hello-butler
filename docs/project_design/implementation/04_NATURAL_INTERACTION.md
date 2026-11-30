# 04 · Natural Interaction

## Objective and scope

Provide one compact chronological conversation for typed messages, faithful transcriptions, Butler answers and questions, proactive content, reminders, achievement confirmation and both briefings. The only natural interaction controls are **Talk** and **Text**. This first milestone lets Butler understand the user and learn context. [Task Fulfillment](06_BUTLER_TASK_FULFILLMENT.md) adds event operations through the same entry point. [Daily Event Management](05_DAILY_EVENT_MANAGEMENT.md) owns direct editing.

## V1 behavior assessment

- Keep V1's press/release capture, visible recording feedback, listen cue, short/silent capture guard and explicit cancellation. V1's widget starts a tap-style Talk session through the resumed app. V2 retains the handoff and proposes an equivalent accessible in-app tap control. Adapt V1's overlay into the primary conversation and remove the separate Order control. [V1 MainScreen.startCapture/finishCapture/cancelCapture](../../../client/app/src/main/java/com/hellobutler/app/ui/main/MainScreen.kt) · [V1 ButlerControlBar](../../../client/app/src/main/java/com/hellobutler/app/ui/main/ButlerControls.kt)
- Keep the pending indicators and text-first rendering. V1 `persistCompleted` and `ensureAudio` handle result persistence and audio readiness separately. Replace the three-mode input contract with one purpose and two media types. Consult request supersession boundaries and durable request handling. [V1 ButlerRepository](../../../client/app/src/main/java/com/hellobutler/app/data/repository/ButlerRepository.kt) · [V1 requests.py](../../../backend/app/application/butler/requests.py)

## Detailed UI design

Use the [shared UI conventions](UI_DESIGN.md). The wireframes show the proposed screen treatment. **Day** is the Daily Events shortcut, and the gear opens Settings.

| Position | Default | Selected block / active action |
|---|---|---|
| Top app bar | Hello Butler · Quick Note, Daily Events and Settings actions | Header stays stable while conversation scrolls |
| Timeline upper/middle | Left Butler bubbles and event blocks, right user bubbles. Compact wrapping text; no repeated avatars, sender labels or always-visible time | A timestamp appears immediately above the selected item as an overlay in the viewport. The row keeps its original size and neighbors keep their positions |
| Timeline tail | Latest entries, with pending/failed state beside its own message | New entries follow when already near the bottom. Preserve the reading position while viewing older messages, and offer a way to jump to the latest |
| Footer | **Talk** and **Text** above the navigation inset | Talk swaps to Listening and Cancel feedback. Text opens an inline keyboard-aware composer with draft, Send and Cancel. Keep the timeline visible |

Tapping non-control content selects the item, tapping again clears it, and another block replaces the selection. A control inside a block performs its own action. If text view is at the top edge, render the timestamp in the overlay layer over the nearest available inset without moving the list. Layer the selected timestamp without shifting rows; clamp it to the visible timeline edge if necessary. Preserve text hierarchy at large font sizes; wrap action labels or flow to another line. Expose sender, time, pending state and event actions in accessibility semantics even when visually compact. Pulling up the keyboard keeps the focused composer and Send visible. Empty history shows one brief invitation to Talk or Text.

### Conversation screen wireframes

~~~text
Empty                                 Normal
+--------------------------------+    +--------------------------------+
| Hello Butler   [Note][Day][⚙]  |    | Hello Butler   [Note][Day][⚙]  |
+--------------------------------+    +--------------------------------+
|                                |    |        What do I have today?   |
|                                |    |                                |
|     What can I help with?      |    | Two work sessions and English  |
|                                |    | practice.                      |
|                                |    |                                |
|                                |    | [ Morning exercise           ] |
|                                |    | [ Begins in five minutes.    ] |
+--------------------------------+    +--------------------------------+
|     [Talk]         [Text]      |    |     [Talk]         [Text]      |
+--------------------------------+    +--------------------------------+
~~~

~~~text
Active recording                      Text composer
+--------------------------------+    +---------------------------------+
| Hello Butler   [Note][Day][⚙]  |    | Hello Butler   [Note][Day][⚙]   |
+--------------------------------+    +---------------------------------+
| Scrolling conversation         |    | Shortened scrolling timeline    |
|                                |    +---------------------------------+
|                                |    | [ Remind me at six     ] [Send] |
+--------------------------------+    | [Cancel]                        |
| [Listening… 00:03]    [Cancel] |    +---------------------------------+
| Release to send                |    | Android keyboard                |
+--------------------------------+    +---------------------------------+
~~~

An accessible tap recording places **Stop and send** beside Cancel instead of a hold hint. Permission denial leaves Text available and explains how to enable the mic. In text composition Send is disabled for a blank draft. The timeline is the scroll area and the controls shown below the divider stay fixed above the IME.

~~~text
Online pending              Offline pending             Failed
+-----------------------+    +------------------------+    +-----------------------+
|       How is my day?  |    |       How is my day?   |    |       How is my day?  |
|       Processing…     |    |                        |    |       Could not send  |
|                       |    | Waiting for connection |    |       [Retry]         |
+-----------------------+    +------------------------+    +-----------------------+
| [Talk]        [Text]  |    | [Talk off] [Text off]  |    | [Talk]        [Text]  |
+-----------------------+    +------------------------+    +-----------------------+
~~~

The pending and failure labels attach to that request. The offline label reads **Waiting for connection** in the app and appears once. Status never appears as a Butler message. Retry reconciles the same request identity when the result is uncertain.

~~~text
Unselected                            Selected
|          Earlier message       |    |          Earlier message       |
|                                |    |  06:25 (overlay above block)   |
| [ Morning exercise           ] |    | [ Morning exercise           ] |
| [ Begins in five minutes.    ] |    | [ Begins in five minutes.    ] |
|          Next message          |    |          Next message          |
~~~

The selected example uses the same row boundaries. Render the timestamp in the overlay layer, with no additional item or remeasure. Exact first visibility and ordering anchor for event blocks are open. See the [achievement phase wireframes](08_EVENT_EXECUTION.md#morning-exercise-phase-wireframes) and the [Morning Brief](09_MORNING_BRIEF.md#briefing-and-administrator-wireframes) and [Evening Summary](10_EVENING_SUMMARY.md#summary-wireframes) block variants.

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
3. Apply accepted actions via [Context](03_PERSONAL_CONTEXT.md) or [Task Fulfillment](06_BUTLER_TASK_FULFILLMENT.md), checking cancellation and revisions at the mutation boundary.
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

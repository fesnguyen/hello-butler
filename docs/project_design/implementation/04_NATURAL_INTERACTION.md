# 04 · Natural Interaction

## Objective and scope

Provide one compact chronological conversation overlay for typed messages, faithful transcriptions, Butler answers and questions, proactive content, reminders, achievement confirmation and both briefings. The overlay is opened from the fixed **Talk** and **Text** controls on the Daily Events main screen. Application Talk uses press-and-hold; widget Talk uses tap-to-start. This first milestone lets Butler understand the user and learn context. [Task Fulfillment](06_BUTLER_TASK_FULFILLMENT.md) adds event operations through the same entry point. [Daily Event Management](05_DAILY_EVENT_MANAGEMENT.md) owns direct editing.

## Detailed UI design

Use the [shared UI conventions](UI_DESIGN.md). The approved overlay treatment is defined in UI_DESIGN.md; the wireframes illustrate behavior. The main screen supplies the fixed Talk and Text controls; Profile navigation belongs to the anchored dropdown.

| Position | Default | Selected block / active action |
|---|---|---|
| Overlay header | Butler identity, compact subtitle and Close action | Header stays stable while conversation scrolls |
| Timeline upper/middle | Left Butler bubbles and event blocks, right user bubbles. Compact wrapping text; no repeated avatars, sender labels or always-visible time | A timestamp appears immediately above the selected item as an overlay in the viewport. The row keeps its original size and neighbors keep their positions |
| Timeline tail | Latest entries, with pending/failed state beside its own message | New entries follow when already near the bottom. Preserve the reading position while viewing older messages, and offer a way to jump to the latest |
| Footer | **Talk** and **Text** above the navigation inset | The two equal idle buttons have leading icons and identical outlined styling; Talk shows temporary recording feedback. Text opens an inline keyboard-aware composer with a retained draft and Send. Keep the timeline visible |

Tapping non-control content selects the item, tapping again clears it, and another block replaces the selection. A control inside a block performs its own action. If text view is at the top edge, render the timestamp in the overlay layer over the nearest available inset without moving the list. Layer the selected timestamp without shifting rows; clamp it to the visible timeline edge if necessary. Preserve text hierarchy at large font sizes; wrap action labels or flow to another line. Expose sender, time, pending state and event actions in accessibility semantics even when visually compact. Pulling up the keyboard keeps the focused composer and Send visible. Empty history shows one brief invitation to Talk or Text.

### Conversation screen wireframes

~~~text
Empty                                 Normal
+--------------------------------+    +--------------------------------+
| Hello Butler         [+][Profile]  |    | Hello Butler         [+][Profile]  |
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
| Hello Butler         [+][Profile]  |    | Hello Butler         [+][Profile]   |
+--------------------------------+    +---------------------------------+
| Scrolling conversation         |    | Shortened scrolling timeline    |
|                                |    +---------------------------------+
|                                |    | [ Remind me at six     ] [Send] |
+--------------------------------+    | [Cancel]                        |
| [Listening… 00:03]    [Cancel] |    +---------------------------------+
| Release to send                |    | Android keyboard                |
+--------------------------------+    +---------------------------------+
~~~

In the main app, press and hold **Talk** to record and release to submit valid speech. No separate tap-to-talk control is shown in the application. A tap on [widget Talk](11_HOME_SCREEN_WIDGET.md#talk-and-navigation) starts visible recording in the foreground conversation and shows **Stop and Send** and **Cancel**. Permission denial leaves Text available and explains how to enable the mic. In text composition Send is disabled for a blank draft. The timeline is the scroll area; the overlay composer stays above the IME and the main footer owns the only Talk/Text controls.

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
| Tap Text, type, then Send | Keep draft until it is durably accepted locally. Blank input disables Send. Render the typed text and pending state immediately | Place the actual reply in the same timeline. Closing Conversation leaves the draft available in the same session. If the draft has text, allow returning to it in the same session |
| Hold Talk, speak, release | On actual recording start show mic feedback and play listening cue. Validate capture before creating or superseding a request | Send eligible audio and render faithful transcript when received. A quick release or silent clip returns idle without an error bubble. Cancel, sliding outside the active gesture, leaving the recording context or permission failure discards the clip and sends nothing |
| Tap widget Talk | Start the same foreground capture after permission, with visible **Stop and Send** and **Cancel** controls | Stop and Send submits only eligible speech. Cancel discards the recording; denial leaves Text available and explains how to enable the mic |
| Submit valid input while previous online work is pending | Mark older unfinished request superseded, queue cancellation, show latest as pending | Discard obsolete progress and stop uncommitted work. If older work already committed, reflect accepted changes and its actual persisted outcome rather than undoing it |
| Submit offline | Save one eligible request and show **Waiting for connection** | Disable additional submissions while it remains unresolved. Reconnect resumes the same request ID. Terminal success, failure or permitted cancellation restores controls |
| Tap a block | Toggle its timestamp without layout changes | A briefing review or achievement action inside the block keeps its own behavior |

## Business rules

Both media types have the same intent capabilities. Hold and tap are presentation gestures over one interaction path. Both use the same input validation, submission, supersession, cancellation, offline restrictions, conversation persistence, LangGraph processing and text response. Use relevant Personal Context, Daily Events, current input, eligible pending clarification information and [recent conversation](../TECHNICAL_DESIGN.md#recent-conversation-selection) before asking one targeted clarification. Reply neutrally if preferred address is unknown. Validate empty/invalid input before supersession. Prefer one LangGraph AI invocation for an ordinary natural interaction attempt including transcription; local speech presence checks establish eligibility and do not replace the faithful transcript. Store original typed text or faithful transcript plus actual delivered response. Ordinary answers create no mutations. Independent intents may succeed while dependent operations wait. Supersession never cancels scheduled assistance or reverses committed mutations.

## Execution flows

1. Accept eligible text/audio and persist its request ID and canonical input reference. Supersede older unfinished natural requests only after validation.
2. Backend gathers relevant account-scoped context and record revisions. Run one processing attempt and obtain transcript when applicable, decisions and provisional response.
3. Apply accepted actions via [Context](03_PERSONAL_CONTEXT.md) or [Task Fulfillment](06_BUTLER_TASK_FULFILLMENT.md), checking cancellation and revisions at the mutation boundary.
4. Persist actual outcomes and canonical reply. Reconcile the timeline by ID through retry, restart or any delivery channel. The reply is text only.

## Information and state requirements

Conversation entry ID, account, author/kind, canonical text, timestamp and request ID when applicable. Requests retain media kind, attempt, eligible input, pending/accepted/processing/resolved/failed/superseded state and actual outcomes. Event blocks are projections by Daily Event ID, never copied editable events. Generated content references its intended event; a single event should not appear twice because its personalized text is available both through scheduling and conversation.

## Edge cases and recovery

Empty audio detected during local validation must not cancel an active request. A stale result cannot overwrite the new pending interaction. Upload/result loss is reconciled by original request ID before retrying. Retrying an ambiguous result queries or resends the same identity safely; a new attempt after definitive failure still respects accepted operations. Restart preserves unresolved offline state. User scrolling survives incoming updates. A deleted event disappears and clears its selected timestamp.

## Acceptance scenarios

- **Given** no known work hours, **When** the user says “I work from home Monday to Friday,” **Then** Butler remembers the workdays and asks only for missing relevant hours. “Nine to six, lunch around noon” enriches the existing understanding.
- **Given** valid speech in the app or widget flow, **when** the user releases held Talk or selects **Stop and Send**, respectively, **then** both produce the same voice interaction type and update the same conversation through LangGraph.
- **Given** a valid request running, **when** the next Talk recording is silent, invalid or cancelled from either entry point, **then** nothing submits and the running request stays active.
- **Given** seven eligible account messages in the last 30 minutes and an older message, **when** Butler processes a new request under the defaults, **then** it receives the newest six in chronological order. All stored messages remain in history and applicable long-term preferences remain available.
- **Given** a voice request goes offline after local acceptance, **When** the user reopens the app, **Then** the single queued submission remains visible and resumes under the same ID.
- **Given** an event block at 06:25, **When** it is selected, **Then** its timestamp appears above the block with identical row heights and no popup.

## Implementation boundaries and verification

Client owns lifecycle, permissions, pending display and conversation rendering. Backend owns interpretation, request deduplication and cancellation safety. Test validation-before-supersession, replay of accepted request IDs, faithful transcription and independent intents. On Android verify hold/release, tap/cancel, inline composer, no-reflow timestamp and accessibility. Event visibility and ordering anchor remain [open](README.md#open-product-decisions).

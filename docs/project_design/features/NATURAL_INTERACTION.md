# Natural Interaction

## Purpose

Allow the user to communicate naturally with Butler without needing to understand application commands or interaction modes.

## 1. Unified Interaction

Butler accepts voice and text input with equivalent capabilities.

Orders and conversations are not separate interaction modes.

Butler can answer ordinary questions without requiring a change to personal context or Daily Events.

Butler’s conversational responses and questions are text only. Talk accepts voice and displays a faithful transcription in the same conversation.

## 2. Understanding Intentions

Butler interprets messages using relevant personal context, recent conversations and current circumstances.

A single message may contain multiple intentions.

**Example:**

User: “I love going to the beach, and I'm going there tomorrow at 4 PM.”

Expected behavior:

- Remember the beach preference.
- Record the beach visit as time-bound personal context applicable tomorrow at 4 PM.
- Present the visit in Upcoming Events according to [Daily Planning](DAILY_PLANNING.md#7-upcoming-events).
- Acknowledge both outcomes.

## 3. Decision-Making

Butler independently determines flexible details when sufficient information is available.

Clarification is required only when essential information cannot reasonably be determined.

| User request | Expected behavior |
|---|---|
| I have a meeting with John this afternoon. | Ask for the meeting time. |
| I'm going to the beach this afternoon. | Select a suitable available time. |
| I prefer waking up at 7 AM. | Update the preference. |

Feature-specific decisions must follow the requirements of the corresponding feature.

## 4. Follow-up Interactions

Butler understands follow-up messages in relation to the relevant previous interaction.

**Example:**

User: “I have a meeting with John this afternoon.”

Butler: “Certainly, Sir. At what time is your meeting with John?”

User: “At 3 PM.”

Butler understands that 3 PM refers to the meeting and processes the request accordingly.

Users can naturally correct Butler's understanding or previous decisions.

## 5. Responses

Butler communicates according to the outcome of an interaction.

| Response purpose | When applicable |
|---|---|
| Answer | The user asks a question. |
| Acknowledgment | A request has been understood or successfully handled. |
| Clarification | Essential information is missing. |
| Confirmation | A decision requires user approval. |
| Explanation | A request cannot be fulfilled or requires additional information about the outcome. |

Prefer acknowledgment over unnecessary confirmation.

Communicate significant decisions clearly and never claim that an unsuccessful action succeeded.

Communication follows the shared language and personality requirements in [Product Principles](../PRODUCT_PRINCIPLES.md).

## 6. Processing and Recovery

Validate input before expensive processing. Invalid submissions must not supersede valid interactions; consolidate consecutive invalid feedback.

A newer valid interaction supersedes unfinished natural interaction processing. Stop outstanding work and prevent uncommitted decisions from being applied; preserve committed changes. This does not cancel unrelated scheduled Butler responsibilities.

Allow at most one unresolved offline interaction. Preserve it, indicate pending status, disable further submissions and resume when connectivity returns. Restore submission availability after success or failure.

Complete independent intentions where possible; clarify only unresolved intentions. Dependent changes require successful prerequisites. Report actual outcomes, including partial success. Preserve the original text or faithful voice transcription and the actual delivered response in conversation history.

Follow the [Butler processing contract](../TECHNICAL_DESIGN.md#processing-contract) for AI invocation, voice transcription and deterministic failure feedback.

### Behavior examples

- Empty voice input does not cancel a valid request already processing.
- Cancel today's gym session and arrange an unspecified meeting: cancel the gym session and ask for the meeting time.
- A newer valid request arrives during processing: stop the previous unfinished work without undoing committed changes.
- Offline submission: retain one pending interaction and prevent further submissions until it resolves.

## Unified conversation UI

Talk and Text share one compact timeline containing messages and projections of real Daily Events. Event blocks support quick achievement confirmation or appropriate read/listen actions, depending on the event. Use [Natural Interaction](../implementation/04_NATURAL_INTERACTION.md) for presentation, [Shared UI Design](../implementation/UI_DESIGN.md) for navigation, and [Event Execution](../implementation/08_EVENT_EXECUTION.md) for phase behavior. Direct edits belong to Daily Events.

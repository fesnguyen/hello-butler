# Natural Interaction Workflow

## 1. Purpose

Understand user input, determine appropriate actions and communicate actual outcomes through a single AI invocation.

## 2. Related Specifications

- `../PRODUCT_PRINCIPLES.md`
- `../features/NATURAL_INTERACTION.md`
- `../features/PERSONAL_CONTEXT.md`
- `../features/DAILY_PLANNING.md`

## 3. Trigger

The user submits voice or text input. Both input types follow the same business workflow.

## 4. Execution Flow

### Phase 1 — Validate Input

Perform multiple fast, inexpensive checks appropriate to the input type before initiating expensive processing.

- Reject empty or invalid input.
- Consolidate consecutive invalid input feedback into a single message.
- Do not interrupt existing valid interactions because of invalid input.

Only valid input proceeds to processing.

### Phase 2 — Gather Information

Gather sufficient information for the AI to understand the situation and make informed decisions:

- Original voice or text input.
- Current local date and time.
- Personal profile and context.
- Relevant recent conversations.
- Relevant Daily Events.
- Applicable product instructions.

Every existing manageable context record and Daily Event must include its stable identifier and relevant attributes.

### Phase 3 — Invoke AI

Perform a single AI invocation to:

- Transcribe voice input into accurate text.
- Understand the user's intentions.
- Evaluate personal context relevance and eligibility.
- Determine context and event changes.
- Resolve flexible scheduling decisions.
- Identify conflicts and missing essential information.
- Prepare a personalized response.

The AI returns structured output:

| Output | Responsibility |
|---|---|
| User message text | Accurate textual representation of the user's input. |
| Context changes | Add, update or remove personal context. |
| Event changes | Add, update or remove Daily Events. |
| Response | Answer, acknowledgment, clarification or confirmation. |

For voice input, minor corrections to grammar, punctuation, hesitation and obvious speech errors are permitted. Preserve the original meaning, intentions, tone and relevant details without summarizing or introducing information.

For text input, preserve the original submitted text.

An interaction may produce context changes, event changes, both or neither.

### Phase 4 — Validate and Apply Changes

The application validates and executes the AI-generated decisions.

| Operation | Behavior |
|---|---|
| Add | Create a record with an application-assigned identifier. |
| Update | Modify an existing record using its identifier. |
| Remove | Remove context or cancel a Daily Event using its identifier. |

Records not referenced by a change remain unchanged.

The application must:

- Validate identifiers, requested changes and applicable business rules.
- Prevent outdated decisions from overwriting newer changes.
- Maintain consistency between related operations.
- Establish the actual outcome of each operation.

Complete independent intentions without waiting for unresolved intentions. Dependent operations must wait until their prerequisites are satisfied.

### Phase 5 — Deliver Response

Deliver the AI-generated response when it accurately represents the actual operation outcomes.

Otherwise, provide an appropriate fallback response without another AI invocation.

Preserve the user's message and Butler's actual delivered response in conversation history.

- Voice input uses the AI-returned transcription.
- Text input uses the original submitted text.

Reflect successful changes in the corresponding user-facing views.

Ordinary interactions conclude with a text response.

## 5. Exception Handling

### 5.1 Invalid Input

Reject invalid input before expensive processing.

Consecutive invalid submissions produce consolidated feedback rather than multiple error messages.

Invalid input must not supersede an existing valid interaction.

### 5.2 Superseded Interaction

A newer valid interaction takes priority over previous unfinished processing.

Stop unnecessary processing and prevent outstanding business operations from the superseded interaction.

Preserve changes that have already been successfully committed.

### 5.3 Offline Interaction

Allow at most one unresolved offline interaction.

1. Preserve the accepted interaction and indicate its pending status.
2. Disable further voice and text submissions.
3. Resume processing when connectivity becomes available.
4. Restore interaction availability when the pending request succeeds or fails.

Do not maintain a queue of multiple offline interactions.

### 5.4 Processing and Operation Failures

Handle unavailable processing, AI failures, invalid AI output and unsuccessful business operations through appropriate fallback responses.

Example:

“I'm having trouble handling your request. Please try again.”

Preserve successful independent operations and communicate their actual outcomes.

Never report unsuccessful operations as successful or invoke AI again solely to generate failure feedback.

### 5.5 Partial Fulfillment

Complete independent intentions when sufficient information and authority are available.

Request clarification or confirmation only for unresolved intentions.

Users may subsequently correct or reverse completed actions through another interaction.

## 6. Example Scenarios

### Scenario A — Voice Interaction and Context Maintenance

Existing context:

- `ctx_001`: I usually wake up at 6 AM.
- `ctx_002`: I feel tired today. Its eligible period has expired.

User speech:

“Uh, from now on, wake me up at seven AM.”

Expected AI output:

- User message text: “From now on, wake me up at 7 AM.”
- Update `ctx_001` with the new waking preference.
- Remove expired `ctx_002`.
- Prepare an appropriate acknowledgment.

The application validates and applies the changes before delivering the response.

### Scenario B — Ordinary Question

User: “What do I have planned this afternoon?”

The AI examines relevant Daily Events and returns an answer without requiring record changes.

### Scenario C — Future Activity

User: “I'm going to the park tomorrow.”

The AI requests the addition of time-bound personal context.

The application creates the context, assigns its identifier and reflects it in Upcoming Events.

The applicable Daily Event is generated through daily planning.

### Scenario D — Partial Fulfillment

User: “Cancel today's gym session and schedule a meeting with John this afternoon.”

The AI requests cancellation of the existing gym event and clarification of the meeting time.

The application cancels the gym event and its associated reminder.

Butler responds:

“Certainly, Sir. I've cancelled today's gym session. At what time is your meeting with John?”

The user may subsequently request restoration of the gym session.

## 7. Workflow Invariants

- Validate input before expensive processing.
- Use one AI invocation per interaction processing attempt, including voice transcription.
- Manage existing records through stable identifiers.
- AI determines decisions; the application validates and executes them.
- Preserve unreferenced records and successfully committed changes.
- Allow at most one unresolved offline interaction.
- Preserve accurate conversation history.
- Never communicate false success.

## 8. Deferred Technical Decisions

- Input validation methods and thresholds.
- Invalid input feedback consolidation.
- Audio-capable AI model selection.
- Structured AI input and output contracts.
- Cancellation and concurrency boundaries.
- Offline persistence and recovery.
- Operation consistency and transaction boundaries.
- Fallback response formatting.

Technical design must preserve this workflow without introducing unnecessary complexity.
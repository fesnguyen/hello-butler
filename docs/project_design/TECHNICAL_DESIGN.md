# Hello Butler — Technical Design

Approved requirements are stated directly. Unresolved policies are tracked in the [implementation roadmap](implementation/README.md#open-product-decisions).

## 1. Purpose and scope

Implement Hello Butler as a fresh application driven by the approved product vision, feature specifications and business workflows. This document defines technical responsibilities, information ownership, contracts and reliability requirements. It does not prescribe individual classes, file layouts or implementation patterns. The implementation agent chooses the simplest sufficient solution and verifies it against the acceptance criteria.

The three business workflows are Butler Processing, Data Management and Daily Event Execution. They are responsibilities, not necessarily separate services.

## 2. Architecture

Use a modular FastAPI backend with PostgreSQL and an Android application using Kotlin, Jetpack Compose and Room. Use authenticated API communication over HTTPS outside the scoped local development connection. Use Android scheduling facilities for local execution and background work for durable synchronization and resource preparation. See [Project Foundation](implementation/00_PROJECT_FOUNDATION.md) for the required stack and [Development](../DEVELOPMENT.md#configuration-contract) for environment variables, defaults and ownership.

```mermaid
flowchart TD
    UI[Android UI] --> Local[Local data management]
    UI --> Interaction[Interaction submission]
    Local <--> API[Authenticated backend API]
    Interaction <--> API
    Local --> Execution[Daily event execution]
    Execution --> Resources[Local resources and playback]
    Execution --> API
    API --> Processing[Butler processing with LangGraph]
    Trigger[Backend nightly trigger] --> Processing
    API --> Data[Authoritative data management]
    Processing --> AI[AI provider]
    Processing --> Data
    Data --> DB[(PostgreSQL)]
    API --> Speech[Briefing speech generation]
```

### Backend responsibilities

- Authenticate requests and enforce user ownership.
- Maintain authoritative synchronized personal context, daily events, conversation history and generated content.
- Perform intelligent processing, validate decisions and apply accepted changes.
- Initiate nightly preparation independently of Android availability.
- Provide synchronization and coordinate approved remote briefing speech generation. Speech generation uses remote providers. The app can play previously prepared audio offline.

### Android responsibilities

- Capture voice and text, display interaction progress and actual responses.
- Maintain durable local data and pending edits; provide offline viewing and direct editing.
- Synchronize accepted changes and prepare local resources.
- Schedule, validate and execute reminders and special events on the device.
- Record actual delivery outcomes and synchronize them when possible.

Do not introduce microservices, a generic agent framework, message brokers or additional persistence systems without a demonstrated requirement.

## 3. Information design

The following are logical records, not a mandatory table-per-record schema. Use stable identifiers, explicit ownership, typed fields and database constraints. Store instants unambiguously and retain local calendar semantics for routines and events.

| Information | Essential attributes | Ownership |
|---|---|---|
| User profile and settings | User ID, optional personal information, IANA time zone, delivery preferences | Backend; local synchronized copy |
| Personal context | ID, user ID, content, category, optional validity dates, recurrence/commitment information, version, deletion marker | Backend accepted state; local pending edits |
| Daily event | ID, user ID, local date, title, optional description/start/end/duration, scheduling precision, achievement classification and applicable outcome, event lifecycle, reminder requirements, source occurrence identity, explicit overrides, version | Backend accepted state; local pending edits |
| Generated content | Intended event, text, generation purpose, relevant input revision, validity | Backend; local prepared copy |
| Interaction | Request ID, input or faithful transcription, processing state, actual response, timestamps | Backend and durable client request state |
| Execution occurrence | Event ID, execution purpose, schedule identity, actual outcome and timestamps | Executing device; synchronized result |
| Pending change | Operation ID, target record, intended mutation, base revision, synchronization state | Originating device until acknowledged |
| Prepared resource | Content/configuration identity, local location, readiness and integrity | Device |
| Morning sequence configuration | Ordered supported operations, configuration revision, referenced resources | Administrator-controlled backend; local prepared copy |

Upcoming Events are derived from eligible Personal Context, not independently maintained records. A daily plan is a collection of daily occurrences; introduce a separate plan record only if necessary for preparation tracking or consistency.

### Identity and lifecycle

Generated occurrences need stable identity across retries and rescheduling. Associate recurring occurrences with their source and intended occurrence date where applicable. Do not use list position or mutable title as identity. Preserve explicit overrides and cancellation markers. Expiring context must not erase historical events.

Distinguish reversible achievement for achievable events (unknown, completed, not completed), event lifecycle (active, cancelled, deleted), and delivery outcome (pending, delivered, partial, failed, skipped). Non-achievable events have delivery outcomes without achievement. See [Daily Event Management](implementation/05_DAILY_EVENT_MANAGEMENT.md) for mutation invariants.

## 4. Butler Processing

Use LangGraph for Butler processing. Use one cohesive processing entry point with purpose-specific input selection, allowed decisions and output validation. This is a logical contract, not a requirement for a single endpoint or class.

| Purpose | Input | Expected output |
|---|---|---|
| Natural interaction | Voice or text, relevant context, recent conversation, relevant events, local time | Faithful user text, optional scoped mutations, response or clarification |
| Nightly preparation | Target local date, applicable context, existing occurrences and overrides | Plan changes, Morning Brief content, optional context maintenance |
| Briefing refresh | Accepted plan and relevant changed circumstances | Updated briefing, optional context maintenance |
| Evening Summary | Known daily outcomes, relevant context and tomorrow's commitments | Fresh summary, optional context maintenance |

### Processing contract

A request carries an authenticated user identity, unique request identity, purpose, relevant target date and input when applicable. Gather only information relevant to that purpose, including stable record IDs and revision information for mutable records.

AI output is structured: faithful transcription when applicable, proposed context and event operations, dependencies between operations, clarification needs and generated content. Existing records are referenced by ID. The application assigns new persistent identities. Validate types, ownership, scope, temporal rules and permitted actions before applying anything. Treat AI output as untrusted data.

Prefer one AI invocation for an ordinary natural interaction attempt, including transcription when applicable. Prefer one invocation for nightly planning and Morning Brief together. Do not invoke AI solely to produce failure feedback. The application constructs truthful outcome feedback when proposed success statements no longer match actual results.

Independent valid intentions may succeed separately; dependent operations must not proceed when prerequisites fail. Ordinary questions require no mutations. Context maintenance must preserve future and uncertain information.

### Recent conversation selection

For ordinary natural interaction, `BUTLER_HISTORY_WINDOW_MINUTES` defaults to 30 minutes and `BUTLER_HISTORY_LIMIT` defaults to six individual messages. Use the processing time as the reference. Filter eligible stored conversation messages to the authenticated account and the configured window, including its cutoff. Select the newest messages up to the configured count, then present them to the model in chronological order. Use a consistent order when timestamps match.

This selection only bounds the messages supplied to the model. It leaves persistent conversation history intact. Select applicable long-term Personal Context and relevant Daily Events independently. Pass the current user input separately. Pending clarification information, when eligible, is a separate input governed by the [clarification and retention policy](implementation/README.md#open-product-decisions).

### Interaction lifecycle

Validate input before superseding previous work. Empty input must not cancel a valid interaction. A newer valid interaction cancels unfinished natural interaction processing, but not unrelated scheduled responsibilities or already committed changes. Check cancellation at the mutation boundary, not only during AI processing.

Persist request identity and state sufficiently to recover from connection loss. Repeated submissions of the same request must not repeat committed mutations. Allow at most one unresolved offline interaction; disable further submission until it resolves. Store actual delivered response and faithful user text in history. Conversational responses are text only.

## 5. Data Management

All mutation origins follow the same business validation rules: direct edits, AI decisions and synchronization. Do not require AI for deterministic edits.

1. Identify the record, user, origin and intended scope.
2. Validate ownership, current revision and business constraints.
3. Apply accepted changes transactionally where dependencies require it.
4. Evaluate affected generated occurrences and content; preserve unrelated records and explicit overrides.
5. Publish accepted changes for synchronization and execution reconciliation.

### Synchronization contract

The backend is authoritative for accepted shared state. Android maintains a durable local working copy and pending operations. A direct offline edit updates local state and records its pending operation atomically. Synchronization uploads pending operations and retrieves accepted changes, including deletions. Acknowledge operations by stable operation ID; retries must be idempotent.

Use record revisions to detect stale writes. AI decisions must be checked against the relevant revisions captured before processing. Never silently overwrite a newer explicit user edit with an older AI result or stale server snapshot. Do not use device wall-clock timestamps alone to resolve conflicts. Where ordering or intent is ambiguous, preserve pending user intent and expose the conflict for resolution. Keep unrelated edits intact.

Use incremental synchronization or another simple reliable reconciliation mechanism; push notifications may signal changes but must not be the only recovery mechanism. Synchronize on reconnection and appropriate application lifecycle events. Do not repeat scheduled delivery as a side effect of synchronization.

## 6. Daily lifecycle

- Evening Summary: generate fresh content at the eligible evening execution time, using actual known outcomes and tomorrow's known commitments. Optional follow-up is normal interaction.
- Nightly preparation: backend determines the upcoming local date and prepares its plan and Morning Brief independently of user response or device availability.
- Resource preparation: Android synchronizes accepted events and prepares required offline resources before execution.
- Morning Brief: execute the configured morning sequence using valid prepared resources.
- Throughout the day: process interactions, apply scoped changes and execute scheduled assistance.

Nightly preparation must be idempotent per user and target date, preserve cancellations and explicit changes, and recover useful remaining activities after failure. Revalidate relevant inputs before accepting AI output. Never deliver briefing content inconsistent with accepted plan changes; refresh it independently if necessary. Time zone changes require reevaluation of future local schedules without duplicating completed occurrences.

## 7. Daily Event Execution

Use one logical execution flow for scheduled assistance. [Event Execution](implementation/08_EVENT_EXECUTION.md) owns scheduling, preparation, playback and recovery behavior. Event requirements determine whether notification, speech, configured sequence or no delivery is necessary. Reminder lead time applies to any eligible event, not only a dedicated reminder category.

### Preparation

Derive execution occurrences from accepted local event information. Register future schedules independently of resource readiness. Prepare required speech and sequence assets in background work, store them durably, and validate readiness before claiming offline availability. Reuse resources only when content and configuration remain valid. Rescheduling invalidates old triggers but need not regenerate unchanged content.

### Execution

1. Receive trigger carrying event identity and intended occurrence identity.
2. Retrieve latest local event state and validate schedule, cancellation, timeliness and duplicate execution.
3. Claim eligible occurrence durably to prevent concurrent duplicate delivery.
4. Determine delivery requirements and applicable preferences; evaluate permissions, device conditions and resource readiness.
5. Deliver notification, audio or configured sequence; request fresh backend content for Evening Summary.
6. Record actual outcome and synchronize it when possible.

Obsolete triggers stop without changing the current occurrence outcome. Recovery reconciles future schedules and still-eligible pending work. Do not automatically replay expired or interrupted experiences. Explicit replay is separate from automatic execution; viewing text does not initiate playback.

### Audio and configuration

Support an administrator-configurable ordered morning sequence containing speech, music or other approved audio, guidance and waiting periods. Validate configuration and referenced resources before activation. Use a bounded set of typed operations, not arbitrary executable instructions. Prepare the active sequence and personalized content locally. Respect user delivery preferences, audio focus and Android permissions. If personalized content is missing or stale, provide valid available wake-up assistance and truthful fallback; record partial delivery. For ordinary reminders, timely notification is the fallback when compatible audio is unavailable. See [Event Execution](implementation/08_EVENT_EXECUTION.md) for playback and the roadmap for unresolved generation policies. Evening Summary requires connectivity for fresh generation; use a timely generic notification when possible if generation fails.

## 8. Communication contracts

Define authenticated API operations for interaction submission/status/cancellation, data synchronization, direct mutations where needed, generated content retrieval, speech resources, execution outcomes and administrator configuration. Prefer a small coherent API surface; exact paths and DTO names are implementation decisions.

Contracts must distinguish accepted, pending, completed, cancelled, validation failure, conflict and temporary failure. Include stable identifiers, relevant revisions and structured error details. Use bounded retries for transient failures and never retry permanent validation failures blindly. Resource downloads must be authorized and associated with the intended content revision.

## 9. Reliability and security

- Enforce user ownership at every backend data and resource boundary; administrator operations require separate authorization.
- Keep provider credentials server-side; protect authentication tokens on Android. Scope cleartext to local development and require HTTPS for production traffic. Avoid logging private context, voice content or credentials unnecessarily.
- Validate AI outputs and administrator configuration; neither can bypass application authorization or execute arbitrary code.
- Use transactions and durable idempotency identities for operations with side effects. Avoid holding database transactions open during AI or network calls.
- Handle cancellation and stale revisions at commit boundaries. Recover interrupted work without duplicating mutations or automatic delivery.
- Respect Android permission and background execution limitations; report unavailable capabilities rather than claiming guaranteed delivery.
- Record operational failures with correlation identifiers and minimal sensitive data. Define retention and deletion policies before production use.

## 10. Verification and acceptance

| Scenario | Required result |
|---|---|
| Ordinary question | Accurate response without unnecessary mutation |
| Cancel gym and request meeting with missing time | Cancellation succeeds; meeting clarification remains |
| Empty voice submission | Existing valid request is unaffected |
| Configured history window and cap | Exclude messages from other accounts and outside the window. Supply at most the configured number of newest eligible messages in chronological order while preserving stored history. Verify the defaults and an overridden window and cap |
| New valid interaction during processing | Uncommitted superseded decisions cannot apply |
| Offline interaction | One pending request, further submission disabled until resolved |
| Offline context edit | Durable local change; synchronization preserves intent |
| AI decision conflicts with newer edit | Stale conflicting operation rejected |
| Nightly preparation repeats | No duplicate occurrences or restored cancellations |
| Plan validation rejects part of proposal | No inconsistent briefing is delivered |
| Tomorrow's commitment changes | Only affected occurrences and invalid resources change |
| Morning Brief due offline | Valid prepared sequence executes locally |
| Reminder lead time on ordinary event | Delivery occurs at configured reminder time |
| Old trigger after rescheduling | No delivery or alteration of current outcome |
| Duplicate trigger | No duplicate automatic delivery |
| Expired reminder after recovery | No automatic replay |
| Reminder delivered | Activity completion is not inferred |
| Evening Summary offline | Truthful fallback, no fabricated summary |
| User ignores Evening Summary question | Nightly preparation proceeds |

Use focused unit tests for business invariants, integration tests for persistence and synchronization, and Android device/emulator verification for scheduling, permissions, offline behavior and playback. Add regression coverage as implementation matures.

## 11. Implementation strategy

Implement and functionally verify cohesive vertical slices in the order specified in the [roadmap](implementation/README.md) using an isolated development environment. [Production deployment](../DEPLOYMENT.md) follows implementation and functional verification as a separate phase. Production rollout contracts and operations are outside the implementation gates. Each initiative defines its scope, contracts, behavior scenarios and verification. The agent may choose file organization, class boundaries, libraries and internal algorithms, provided the design and acceptance criteria are satisfied. Avoid speculative abstractions and duplicate sources of truth.

## 12. Decisions requiring finalization before affected implementation

Resolve affected policy items in the [roadmap](implementation/README.md#open-product-decisions) before coding, including scheduling windows, audio formats, multi-device ownership, provider identity and retention. The foundation and LangGraph requirement apply from their respective stages.

## 13. Unified timeline and staged implementation

Conversation, notifications and the widget share account-scoped data from owning features. Conversation projects accepted messages and Daily Events. Notification phases use the same event identity and shared achievement mutation. The widget projects recent authorized conversation blocks and routes Talk to foreground capture. See [Event Execution](implementation/08_EVENT_EXECUTION.md) and [Home Screen Widget](implementation/11_HOME_SCREEN_WIDGET.md) for surface-specific behavior.

Start with a clean Project Foundation in `backend/` and `client/`, then build functional slices from Authentication through Home Screen Widget. Use the [implementation roadmap](implementation/README.md) for stage gates and the [shared UI design](implementation/UI_DESIGN.md) for navigation and visual conventions. Resolve open decisions before the affected behavior is implemented.

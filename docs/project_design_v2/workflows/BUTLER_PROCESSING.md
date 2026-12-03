# Butler Processing Workflow

## Purpose

Understand circumstances, evaluate relevant personal context, decide appropriate changes and generate personalized content. Natural interaction, nightly preparation and evening summary are use cases of this responsibility, not independent AI engines.

See the [product principles](../PRODUCT_PRINCIPLES.md) and the owning [feature specifications](../features/). This document describes orchestration, not a mandated class, endpoint or model.

## 1. Processing purposes

| Purpose | Trigger | Expected output |
|---|---|---|
| Natural interaction | Valid voice or text submission | Faithful user text, optional context/event changes, text response |
| Nightly preparation | Upcoming day requires preparation | Daily plan changes, optional context maintenance, Morning Brief content |
| Morning Brief refresh | Material change invalidates prepared content | Updated briefing, optional context maintenance |
| Evening Summary | Eligible evening event execution | Fresh summary, optional context maintenance |

Only allow decisions relevant to the processing purpose. Content generation does not inherently authorize unrelated event changes.

## 2. Common execution flow

Use LangGraph for the shared Butler processing mechanism. Natural interaction, intent understanding, Personal Context and Daily Event proposals, task fulfillment, automatic planning, Morning Brief and Evening Summary use purpose-specific inputs and outputs through this mechanism. Deterministic validation and commits enforce permissions, dependency order, current revisions and cancellation.

1. Validate trigger and purpose. Reject invalid user input before expensive processing; check scheduled eligibility and whether preparation is already satisfied.
2. Gather relevant local date/time, target date, profile, context, recent conversations, events, actual outcomes and applicable instructions. For ordinary interaction, apply the [recent conversation selection contract](../TECHNICAL_DESIGN.md#recent-conversation-selection) to stored messages. Gather current input, eligible pending clarification information, Personal Context and Daily Events independently of that window. Include stable identifiers and relevant attributes for manageable records.
3. Invoke AI with purpose-specific information. For ordinary natural interaction, prefer one invocation per attempt including voice transcription; preserve submitted text or faithful transcription. Prefer one invocation for nightly plan and briefing generation.
4. Receive structured decisions: optional context changes, optional event changes, generated content and user message text when applicable. Ordinary questions need no mutation. Context cleanup must respect future eligibility and uncertain information.
5. Validate and apply decisions through [Data Management](DATA_MANAGEMENT.md). Preserve successful independent operations; dependent operations wait for prerequisites.
6. Handle actual outcomes: deliver accurate interaction response, persist valid generated content or initiate resource preparation through [Daily Event Execution](DAILY_EVENT_EXECUTION.md). Reject or refresh content inconsistent with accepted changes. Use truthful deterministic fallback feedback rather than another AI call solely for failure messaging.

## 3. Natural interaction

Follow the input validation, supersession, offline and partial fulfillment requirements in [Natural Interaction](../features/NATURAL_INTERACTION.md). New valid interactions supersede only unfinished natural interaction work, not unrelated scheduled processing. Persist the actual delivered response and original text or faithful transcription. Canonical conversational responses are text only.

## 4. Nightly preparation

Determine the upcoming local date and whether preparation is needed. Evaluate applicable routines, fixed commitments, temporary exceptions and existing adjustments. Generate a realistic plan, preserve cancellations, resolve flexible conflicts and expose unresolved fixed conflicts.

Prefer producing Morning Brief content alongside the plan. Validate content against accepted events before preparing resources. If preparation fails, retry while useful; recover the remaining current-day plan when available without retroactive delivery. Changes after preparation affect only relevant records and resources.

## 5. Personalized content

Morning Brief refresh uses the accepted plan and relevant circumstances. Evening Summary uses known outcomes and tomorrow's known commitments; it must not infer completion from reminder delivery. Additional user information is processed as a normal interaction. Nightly preparation does not depend on a response to Evening Summary.

## 6. Cross-workflow scenarios

| Given / When | Then |
|---|---|
| Voice request updates wake-up routine and expired context exists | Transcribe faithfully, propose scoped changes, validate and acknowledge actual results |
| Ordinary question about today's plan | Answer without requiring mutations |
| Cancel gym and arrange meeting with unknown time | Apply independent cancellation and clarify meeting time |
| Nightly preparation succeeds | Persist accepted plan and prepare consistent briefing resources |
| Part of proposed plan is rejected | Preserve valid independent changes; do not deliver inconsistent briefing |
| Tomorrow's commitment changes after preparation | Maintain affected events and refresh material content |
| Evening Summary receives no response | Nightly preparation still proceeds |
| Newer user edit arrives during AI processing | Reject stale conflicting decisions without losing unrelated changes |

## 7. Technical Design boundaries

Define purpose-specific contracts, context selection, AI model, scheduling and retry mechanisms, cancellation boundaries and fallback formatting. Do not infer that shared business processing requires a generic framework or identical prompts.

## Interaction extension

Talk and Text use one processing entry. See [Task Fulfillment](../implementation/06_BUTLER_TASK_FULFILLMENT.md) for intent and outcome handling, and [Event Execution](../implementation/08_EVENT_EXECUTION.md) for deterministic phase copy.

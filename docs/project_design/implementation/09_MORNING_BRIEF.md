# Morning Brief

Status: implementation specification; resolve open decisions before affected coding.

## Objective and scope
Deliver personalized wake-up assistance offline when prepared.
Implement this capability in the V2 foundation; do not implement unrelated future features.

## UI design
Non-achievable event block in conversation, concise content and explicit Listen/Stop when available; full content accessible from Daily Event details, not expanding conversation block. No completion buttons. Admin configuration UI lists ordered steps with add/reorder/remove, resource selection and duration where applicable, validation and save.

## User interaction and business rules
At wake time execute configured speech/music/guidance/waits and personalized briefing; prepare resources beforehand; respect audio preferences and interruption; viewing text does not play; explicit replay does not restart full wake sequence. Missing/stale content uses truthful valid fallback.

## Technical constraints
Admin-authorized typed sequence, versioned assets, local durable preparation; accepted plan only; no hardcoded five-minute sequence.
Follow AGENTS.md; propose concrete implementation and verification before coding. V1 is a behavior reference, not an architecture constraint.

## Acceptance scenarios
Given offline and prepared, execute locally; given changed wake time, old trigger invalid; given missing content, omit inaccurate briefing and record partial delivery.

## Verification
Verify applicable UI states on Android, persistence and failure paths with focused tests. Report unverified cases.

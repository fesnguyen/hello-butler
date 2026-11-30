# Evening Summary

Status: implementation specification; resolve open decisions before affected coding.

## Objective and scope
Review actual achievements and prepare for tomorrow.
Implement this capability in the V2 foundation; do not implement unrelated future features.

## UI design
Non-achievable conversation event block with concise summary and explicit Listen/Stop; full text in event details; no completion buttons. Follow-up uses existing Talk/Text.

## User interaction and business rules
Generate fresh at applicable bedtime-related time online; acknowledge completed achievements, distinguish not completed and unknown, encourage without guilt; preview known tomorrow commitments, no invented outcomes. Offline timely generic fallback if possible; no expired replay; nightly planning independent of response.

## Technical constraints
Use current event achievement states and known context; delivery outcome separate; no extra AI for deterministic confirmation.
Follow AGENTS.md; propose concrete implementation and verification before coding. V1 is a behavior reference, not an architecture constraint.

## Acceptance scenarios
Given exercise confirmed and work unknown, acknowledge only exercise as completed; given offline, no fabricated summary; given ignored follow-up, nightly plan still runs.

## Verification
Verify applicable UI states on Android, persistence and failure paths with focused tests. Report unverified cases.

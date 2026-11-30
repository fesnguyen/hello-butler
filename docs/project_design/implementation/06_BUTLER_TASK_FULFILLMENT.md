# Butler Task Fulfillment

Status: implementation specification; resolve open decisions before affected coding.

## Objective and scope
Extend existing natural interaction to perform requested work.
Implement this capability in the V2 foundation; do not implement unrelated future features.

## UI design
Reuse Talk/Text and compact response bubbles; no action-specific screen or editing menu in conversation. Clarification and actual result appear as normal messages; changed events appear in Daily Events and timeline when eligible.

## User interaction and business rules
Create/update/cancel/query events and future commitments; distinguish today from series; resolve flexible conflicts, preserve fixed commitments, ask essential missing details. Independent intentions may succeed; dependent ones wait. Do not claim success before accepted mutation.

## Technical constraints
Extend existing structured decision contract with scoped event operations; same validation as direct edits; stable IDs and revision checks; no separate AI engine.
Follow AGENTS.md; propose concrete implementation and verification before coding. V1 is a behavior reference, not an architecture constraint.

## Acceptance scenarios
Given move today's exercise, only occurrence changes; given cancel gym and ambiguous meeting, cancel succeeds and ask meeting time; given fixed conflict, preserve commitments.

## Verification
Verify applicable UI states on Android, persistence and failure paths with focused tests. Report unverified cases.

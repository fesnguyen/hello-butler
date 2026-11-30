# Automatic Daily Planning

Status: implementation specification; resolve open decisions before affected coding.

## Objective and scope
Prepare realistic daily plans automatically.
Implement this capability in the V2 foundation; do not implement unrelated future features.

## UI design
Reuse Daily Events and conversation; show accepted plan, compact empty/loading/error states and refresh synchronization; no Create/Recreate Plan button. User edits through event list or asks Butler.

## User interaction and business rules
Nightly prepare upcoming local date before wake where possible; use workdays, days off, wake/bed, interests, commitments and exceptions. Split work sessions where appropriate; optional duration; leave free time. Prefer plan and Morning Brief together; preserve cancellations and explicit changes; retry only while useful.

## Technical constraints
Backend owns nightly trigger; stable occurrence identity; validate accepted plan before content delivery; no duplicate generation or stale overwrite.
Follow AGENTS.md; propose concrete implementation and verification before coding. V1 is a behavior reference, not an architecture constraint.

## Acceptance scenarios
Given weekday with work schedule, generate appropriate sessions; given day off, omit regular work; given repeat trigger, no duplicates; given missing essential information, ask naturally rather than fabricate.

## Verification
Verify applicable UI states on Android, persistence and failure paths with focused tests. Report unverified cases.

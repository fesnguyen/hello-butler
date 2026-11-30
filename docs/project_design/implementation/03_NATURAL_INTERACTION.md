# Natural Interaction

Status: implementation specification; resolve open decisions before affected coding.

## Objective and scope
Deliver one conversation for voice, text and Butler communication; learn personal information.
Implement this capability in the V2 foundation; do not implement unrelated future features.

## UI design
Main screen: compact header with date/time and navigation to Daily Events and account/settings; scrollable chronological bubbles, user right and Butler left, no repeated sender labels or timestamps. Tap a block to toggle timestamp overlay above it without changing layout height. Fixed bottom Talk and Text controls; Text opens inline composer with Send, keyboard and cancel; Talk supports press/hold/release and tap-to-start with Send/Cancel as in V1. Show compact recording/processing/error state; no separate chat overlay or Order mode.

## User interaction and business rules
Reject blank text and silent voice before supersession; preserve typed text and faithful transcription; new valid request supersedes unfinished natural work only; scroll to newest on submission/response when already near bottom, preserve reading position otherwise. Ask microphone permission when needed; denial leaves Text usable. One unresolved offline interaction, disable further submissions until resolved. Text response is always present; optional spoken response/playback follows settings when audio capability is implemented.

## Technical constraints
One AI invocation per attempt, structured context changes and response; validate and apply before truthful confirmation. Durable request identity, cancellation and revision checks. Store real messages only; future event blocks are derived from Daily Events, not duplicate messages. No event editing in conversation.
Follow AGENTS.md; propose concrete implementation and verification before coding. V1 is a behavior reference, not an architecture constraint.

## Acceptance scenarios
Given wake-up time unknown, Butler asks relevant question and remembers follow-up; given known routine corrected, update same record; given silent capture, previous request survives; given newer valid input, stale mutations cannot commit; tapping message shows time without reflow.

## Verification
Verify applicable UI states on Android, persistence and failure paths with focused tests. Report unverified cases.

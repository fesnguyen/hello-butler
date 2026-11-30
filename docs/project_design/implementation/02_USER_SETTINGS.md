# User Settings

Status: implementation specification; resolve open decisions before affected coding.

## Objective and scope
Retain useful V1 profile and delivery preferences.
Implement this capability in the V2 foundation; do not implement unrelated future features.

## UI design
Account menu opens settings with Back, Name editable, Email read-only, Credits read-only, Open Source/OpenAI TTS choice, volume slider with percentage and preview, toggles for spoken reminders, responses and briefings, Personal Context entry and Save.

## User interaction and business rules
Save profile changes with feedback; preview volume while dragging and stop on release; toggle speech independently; show unavailable provider or insufficient credits and use open-source fallback when available; never silently charge for failed generation.

## Technical constraints
Keep user identity separate from editable profile; persist settings per user; server controls credits; audio controls apply consistently across playback. Introduce settings only when corresponding capability exists.
Follow AGENTS.md; propose concrete implementation and verification before coding. V1 is a behavior reference, not an architecture constraint.

## Acceptance scenarios
Given changed name, save and reopen with new name; given zero credits and OpenAI selected, eligible speech uses available fallback; given speech disabled, no automatic speech.

## Verification
Verify applicable UI states on Android, persistence and failure paths with focused tests. Report unverified cases.

# Morning Brief

## Purpose

Help the user wake up comfortably, transition into their morning routine and prepare for the day.

## 1. Timing

Morning Brief is a scheduled event that begins at the user's applicable waking time.

Temporary exceptions take precedence over the regular waking schedule.

## 2. Configurable Morning Experience

The morning experience consists of an ordered, administrator-configurable sequence.

The sequence may contain:

- Welcome and wake-up speech.
- Music playback.
- Encouragement to leave the bed.
- Guidance to drink water or stretch.
- Personalized daily briefing.
- Relevant reminders and personal care advice.
- Waiting periods when appropriate.

The administrator can configure the order, content and applicable duration of these steps.

The experience must allow the user sufficient time to wake up comfortably before receiving the main daily briefing.

Example sequence:

1. Play a welcome speech.
2. Play music for five minutes.
3. Play a speech encouraging the user to leave the bed and drink water.
4. Deliver the personalized daily briefing.

This sequence is illustrative and must not be hardcoded as the only supported experience.

## 3. Personalized Daily Briefing

The briefing describes the applicable day's plan and highlights important commitments, relevant circumstances and useful advice.

The briefing should reflect Butler's understanding of the user rather than mechanically reading a list of events.

Example:

“Good morning, Sir. You have a meeting at nine o'clock this morning. After work, you have grocery shopping planned.

As you mentioned feeling tired yesterday, I recommend taking some time to rest today.”

The briefing is delivered slowly, calmly, professionally and formally.

## 4. User Review

Users can open the Morning Brief event to review their personalized daily briefing content.

Reviewing the event must not automatically restart the morning experience.

## 5. Preparation and Offline Delivery

Prefer preparing personalized briefing content with nightly planning. Prepare required audio and configured sequence resources locally before waking time so the morning experience can execute offline.

Refresh content when material changes make it inaccurate; rescheduling alone does not require regeneration if content remains valid. Never present a rejected plan as accepted.

If personalized content is unavailable or stale, deliver available valid wake-up sequence steps and a truthful notification where possible; omit inaccurate personalized content. Record partial delivery accurately.

Do not automatically restart an expired or interrupted morning experience. Explicit replay of available personalized briefing content is supported separately from automatic execution. Reviewing text does not initiate playback.

### Behavior examples

- Network unavailable at waking time: execute the locally prepared morning experience.
- Wake-up time changes: invalidate the old trigger and preserve valid resources.
- Personalized audio missing: provide available wake-up assistance without claiming the full briefing was delivered.

## Technical Design Decisions

- Supported sequence operations, music sources, resource formats and precise interruption/expiration windows must be specified during Technical Design.

## Unified delivery surface

Morning Brief is non-achievable: one event block in the conversation, no achievement buttons. Full content is available from Daily Event details; explicit replay is distinct from automatic sequence. See [Morning Brief implementation](../implementation/09_MORNING_BRIEF.md) for review, playback and administrator configuration.

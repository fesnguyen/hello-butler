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

## Open Decisions

- Supported sequence operations and configuration boundaries.
- Music sources and selection.
- When personalized briefing content is prepared or refreshed.
- Handling interrupted or missed morning experiences.
- Whether users can manually replay individual parts of the experience.
- Offline availability and recovery.
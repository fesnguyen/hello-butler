# Evening Summary

## Purpose

Help the user conclude the day, reflect on relevant experiences and prepare for rest.

## 1. Timing

The evening experience follows the user's applicable sleeping schedule.

Changes to the sleeping schedule must be reflected in the evening experience.

## 2. Summary Content

The evening summary includes:

- Relevant known information about the day.
- Observations and encouragement.
- Personal care advice when appropriate.
- Encouragement to sleep on time.

The summary should focus on meaningful information rather than mechanically repeating the entire daily plan.

## 3. Activity Accuracy

Distinguish planned activities from confirmed completed activities.

Do not assume an activity occurred merely because it was scheduled.

**Example:** If exercise was scheduled but its completion is unknown, Butler must not claim that the user exercised.

## 4. Delivery

When speech is eligible under the user’s delivery settings, deliver the evening summary in a calm, considerate and professional manner. Keep available text readable independently of playback.

**Example:**

“Good evening, Sir. It is approaching your usual bedtime. I hope your day went well. I recommend getting some rest so you can begin tomorrow feeling refreshed.”

## 5. Upcoming Day and Planning

Preview tomorrow's known commitments and relevant preparation using applicable context. A complete tomorrow plan is not required. Mention meaningful unfinished activities only when supported by known outcomes; do not automatically reschedule them.

Butler may ask for additional information when it materially improves tomorrow's planning. The user's response is a normal interaction. Nightly planning proceeds independently of whether the user responds.

## 6. Generation and Delivery

Generate fresh summary content at the applicable evening execution time using current information. Fresh generation requires connectivity. If unavailable, do not fabricate a summary; provide a timely generic notification when possible and record the unavailable personalized delivery.

Do not automatically deliver expired summaries or restart interrupted experiences. Explicit user requests for available content are separate from scheduled execution.

### Behavior examples

- Reminder delivered but activity outcome unknown: do not claim the activity was completed.
- User changes tomorrow's wake-up time after the summary: nightly planning uses the updated context.
- User does not respond: nightly planning proceeds automatically.

## Technical Design Decisions

- Exact timing relative to bedtime and execution eligibility window must be specified during Technical Design.

## Unified delivery surface

Evening Summary is a non-achievable event and uses actual achievement outcomes from other events as inputs. See [Evening Summary implementation](../implementation/10_EVENING_SUMMARY.md) for presentation and delivery.

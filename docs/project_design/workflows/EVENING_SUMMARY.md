# Evening Summary Workflow

## 1. Purpose

Help the user reflect on the day, understand meaningful outcomes and prepare for rest and the upcoming day.

Evening Summary should provide a considerate conclusion to the day rather than a mechanical activity report.

## 2. Triggers

Evening Summary is associated with the user's planned evening or bedtime.

Its timing may be determined by:

- Regular bedtime preferences.
- Applicable routines.
- Temporary circumstances.
- Explicit user adjustments.

## 3. Required Information

Butler considers relevant information including:

- Current local date and time.
- Today's Daily Events.
- Recorded execution and activity outcomes.
- User adjustments and cancellations.
- Relevant personal context.
- Relevant recent conversations.
- Tomorrow's known commitments.
- Applicable routines and temporary exceptions.

## 4. Evening Summary Preparation

### 4.1. Evaluate the current day

Review today's Daily Events and relevant circumstances.

Distinguish between:

- Activities confirmed as completed.
- Cancelled activities.
- Skipped activities.
- Remaining activities.
- Activities whose real-world outcomes are unknown.

Do not assume that a scheduled activity was completed simply because its scheduled time has passed.

Do not confuse successful reminder delivery with completion of the activity itself.

### 4.2. Identify meaningful outcomes

Select information relevant to the user's reflection.

Consider:

- Important completed activities.
- Significant changes to the original plan.
- Relevant unfinished commitments.
- Circumstances affecting the user's day.

Avoid unnecessary enumeration of routine activities.

### 4.3. Evaluate the upcoming day

Review known commitments, routines and temporary exceptions applicable to tomorrow.

Identify:

- Important upcoming activities.
- Unusual scheduling requirements.
- Relevant preparation.
- Information that may affect nightly planning.

A complete daily plan for tomorrow is not necessarily required at this stage.

### 4.4. Generate personalized content

Prepare a concise and considerate Evening Summary.

The summary should:

- Acknowledge meaningful outcomes from the day.
- Mention relevant unfinished activities when appropriate.
- Preview important upcoming commitments.
- Help the user prepare for rest.
- Reflect relevant personal circumstances.

Butler may naturally request additional information when it would meaningfully improve tomorrow's planning.

Avoid unnecessary questions and confirmations.

## 5. Evening Summary Delivery

### 5.1. Validate the scheduled event

Verify that the scheduled Evening Summary remains applicable.

Do not deliver an obsolete, cancelled or previously executed occurrence.

### 5.2. Deliver the summary

Deliver Evening Summary according to the applicable user preferences and delivery requirements.

The delivery mechanism belongs to Daily Event Execution.

### 5.3. Record the outcome

Record the actual execution outcome.

Do not claim successful delivery when delivery failed.

## 6. Subsequent User Interaction

The user may respond to Evening Summary by providing:

- Additional information about today's activities.
- Corrections to recorded outcomes.
- New commitments for tomorrow.
- Temporary exceptions to regular routines.
- Personal circumstances affecting tomorrow's plan.

These responses belong to Natural Interaction.

Butler determines whether the information requires changes to Personal Context or Daily Events.

Nightly planning subsequently considers the latest available information.

Evening Summary does not require the user to confirm tomorrow's daily plan.

## 7. Behavior Scenarios

### Scenario 1 — Normal evening

Given the user has reached their planned evening time,

When Evening Summary is generated,

Then Butler acknowledges relevant outcomes and provides a concise preview of tomorrow.

### Scenario 2 — Unfinished activity

Given an important activity remains unfinished,

When Evening Summary is generated,

Then Butler may mention it without automatically rescheduling it or claiming it was completed.

### Scenario 3 — Unknown activity outcome

Given a reminder was successfully delivered,

And the actual activity outcome is unknown,

When Evening Summary is generated,

Then Butler does not claim the user completed the activity.

### Scenario 4 — Important upcoming commitment

Given the user has an important appointment tomorrow,

When Evening Summary is generated,

Then Butler may highlight the appointment and relevant preparation.

### Scenario 5 — Additional information

Given Evening Summary previews tomorrow,

When the user requests a later wake-up time,

Then Natural Interaction processes the request and nightly planning considers the resulting temporary exception.

### Scenario 6 — No user response

Given Evening Summary has been delivered,

When the user provides no additional information,

Then nightly planning proceeds without requiring confirmation.

### Scenario 7 — Personal care

Given the user has reported feeling tired,

When Evening Summary is generated,

Then Butler may encourage appropriate rest without inventing health information.

## 8. Expected Outcomes

- The user receives an accurate and considerate reflection on the day.
- Relevant upcoming commitments are highlighted.
- Additional information can be gathered naturally.
- Nightly planning is not blocked by missing user confirmation.
- Activity outcomes and delivery outcomes remain distinguishable.

## 9. Design Considerations

Evening Summary shares context evaluation and personalized content generation responsibilities with Morning Brief and Natural Interaction.

The workflow does not necessarily require a separate intelligent processing engine.

The following require further design review:

- Exact content preparation timing.
- Online and offline delivery requirements.
- Relationship between Evening Summary and nightly planning triggers.
- Representation of confirmed real-world activity outcomes.
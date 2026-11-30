# Morning Brief Workflow

## 1. Purpose

Help the user wake up, understand the upcoming day and prepare for relevant activities.

Morning Brief should feel like a personal butler greeting the user rather than an application reading a schedule.

## 2. Triggers

Morning Brief is associated with the user's planned morning or wake-up time.

Its timing may be determined by:

- Regular wake-up preferences.
- Workday or day-off routines.
- Temporary exceptions.
- Explicit user adjustments.

Content preparation and content delivery are distinct business responsibilities.

## 3. Required Information

Butler considers relevant information including:

- Current local date and time.
- The applicable daily plan.
- Personal information and preferences.
- Morning routines.
- Important commitments.
- Temporary circumstances.
- Relevant recent conversations.

## 4. Morning Brief Preparation

### 4.1. Identify the applicable morning

Determine the date and Daily Event associated with Morning Brief.

Use the latest accepted wake-up time and applicable daily plan.

### 4.2. Evaluate the user's circumstances

Review relevant personal context and scheduled activities.

Identify:

- Important morning activities.
- Significant commitments.
- Unusual changes to the user's routine.
- Relevant temporary circumstances.
- Activities requiring preparation or attention.

Context maintenance may occur as part of this evaluation.

### 4.3. Generate personalized content

Prepare a concise and considerate morning briefing.

The briefing should:

- Greet the user naturally.
- Help the user understand the immediate morning.
- Highlight important commitments.
- Mention relevant changes or unusual circumstances.
- Provide considerate assistance where appropriate.

Avoid mechanically listing every Daily Event.

Do not invent information or describe scheduled activities as confirmed real-world outcomes.

### 4.4. Prepare delivery

Make the generated content available for delivery at the scheduled time.

Where spoken delivery is required, prepare the necessary audio according to the applicable delivery requirements.

Preparation should account for the user's ability to receive Morning Brief when network connectivity is unavailable.

## 5. Morning Brief Delivery

### 5.1. Validate the scheduled event

When the scheduled time arrives, verify that Morning Brief remains applicable.

Consider whether it has been:

- Rescheduled.
- Cancelled.
- Previously executed.
- Superseded by a more recent adjustment.

Do not execute an obsolete scheduled occurrence.

### 5.2. Deliver the briefing

Deliver the prepared Morning Brief according to the applicable user preferences and delivery requirements.

The delivery mechanism belongs to Daily Event Execution.

### 5.3. Record the outcome

Record the actual execution outcome.

Do not represent unsuccessful delivery as successful execution.

## 6. Changes Before Delivery

When relevant information changes before Morning Brief is delivered:

- Determine whether the prepared content remains appropriate.
- Preserve the latest accepted event timing.
- Update prepared content when necessary.
- Avoid unnecessary regeneration when the change does not affect the briefing.

## 7. Behavior Scenarios

### Scenario 1 — Normal workday

Given the user has a normal workday plan,

When Morning Brief is prepared,

Then Butler generates a concise greeting covering the immediate morning and important commitments.

### Scenario 2 — Unusual commitment

Given the user has an important appointment that differs from their regular routine,

When Morning Brief is generated,

Then Butler highlights the appointment and relevant preparation.

### Scenario 3 — Temporary personal circumstance

Given the user recently reported feeling tired,

When Morning Brief is generated,

Then Butler may provide considerate advice without inventing medical information.

### Scenario 4 — Adjusted wake-up time

Given Morning Brief was originally scheduled for 6 AM,

When the user changes tomorrow's wake-up time to 8 AM,

Then Morning Brief follows the latest accepted schedule.

### Scenario 5 — Offline delivery

Given Morning Brief has been prepared successfully,

When its scheduled time arrives without network connectivity,

Then the prepared briefing remains available for delivery.

### Scenario 6 — Cancelled occurrence

Given Morning Brief was scheduled,

When that occurrence is explicitly cancelled,

Then the obsolete scheduled occurrence must not be delivered.

## 8. Expected Outcomes

- Morning Brief reflects the user's relevant circumstances.
- The content is concise, accurate and personalized.
- Delivery follows the latest accepted schedule.
- Prepared content supports offline delivery.
- Execution outcomes are recorded accurately.

## 9. Design Considerations

Morning Brief shares personal context evaluation and personalized content generation responsibilities with Natural Interaction and Evening Summary.

It does not necessarily require an independent intelligent processing engine.

The following require further design review:

- Exact preparation timing.
- Content invalidation and regeneration rules.
- Wake-up and warm-up behavior.
- Delivery fallback when prepared content is unavailable.
- Relationship between content preparation and nightly planning.
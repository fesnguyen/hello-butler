# Daily Event Execution Workflow

## 1. Purpose

Execute the applicable responsibilities associated with Daily Events at their scheduled times.

Provide timely assistance while preventing obsolete, duplicate or inappropriate event execution.

Daily Event Execution is responsible for carrying out scheduled behavior rather than independently deciding the user's daily plan.

## 2. Triggers

Event execution may be initiated by:

- A Daily Event reaching its scheduled execution time.
- A Daily Event reaching an applicable reminder time.
- An explicit user request to execute or replay supported content.

Automatic execution and explicit user-requested playback must remain distinguishable.

## 3. Required Information

Depending on the event, execution requires:

- Daily Event identity.
- Latest accepted event information.
- Scheduled execution time.
- Current local date and time.
- Applicable reminder requirements.
- Applicable delivery requirements.
- Prepared content or audio, when required.
- Relevant execution history.
- Current device capabilities and circumstances.

## 4. Event Preparation

### 4.1. Evaluate execution requirements

When a Daily Event is created or modified, determine what is required for its future execution.

Possible requirements include:

- A scheduled reminder.
- A notification.
- Spoken content.
- Prepared audio.
- Other supported event-specific behavior.

Not every Daily Event requires audio or intelligent content generation.

### 4.2. Prepare required resources

Prepare resources before execution when the event requires them.

Where offline delivery is required, make the necessary resources available locally.

Avoid unnecessary preparation for events that do not require those resources.

### 4.3. Maintain the execution schedule

Ensure the execution schedule reflects the latest accepted Daily Event information.

When an event is rescheduled or cancelled, its previous execution schedule must no longer remain authoritative.

Resource preparation and execution scheduling should not unnecessarily block each other.

## 5. Scheduled Event Execution

### 5.1. Retrieve the applicable event

When an execution trigger occurs, identify the corresponding Daily Event and retrieve its latest available information.

Do not rely exclusively on information captured when the original execution was scheduled.

### 5.2. Validate execution eligibility

Determine whether the event remains eligible for execution.

Consider whether:

- The event still exists.
- The event has been cancelled.
- Its scheduled time has changed.
- The trigger represents an obsolete occurrence.
- The applicable execution has already occurred.
- The event is no longer timely.

Stop execution when the trigger is no longer applicable.

### 5.3. Determine required behavior

Identify the responsibilities associated with the event.

Depending on its requirements, execution may involve:

- Displaying a notification.
- Playing prepared audio.
- Delivering personalized content.
- Performing another explicitly supported action.
- Taking no additional action.

The event's requirements determine its execution behavior.

Avoid introducing independent execution workflows solely because different events require different combinations of behavior.

### 5.4. Evaluate delivery conditions

Consider applicable user preferences and current device capabilities.

Determine whether the required behavior can be performed.

Where the preferred delivery mechanism is unavailable, use an approved fallback when applicable.

Do not invent successful delivery outcomes.

### 5.5. Execute required behavior

Perform the applicable actions.

Examples include:

- Delivering a reminder notification.
- Playing Morning Brief.
- Delivering Evening Summary.
- Providing a spoken reminder.

An ordinary scheduled activity may require no spoken content.

### 5.6. Record the execution outcome

Record the actual outcome of the execution.

Distinguish between:

- Successful execution.
- Unsuccessful execution.
- Execution intentionally skipped.
- Execution prevented because the trigger was obsolete.

Successful delivery of a reminder does not necessarily mean the corresponding real-world activity was completed.

## 6. Event Changes

### 6.1. Event rescheduling

When a Daily Event is rescheduled:

- Preserve its identity where appropriate.
- Update its execution schedule.
- Invalidate obsolete triggers.
- Reevaluate prepared resources when necessary.

### 6.2. Event cancellation

When a Daily Event is cancelled:

- Prevent future automatic execution.
- Invalidate associated execution triggers.
- Preserve cancellation information according to Daily Planning requirements.

### 6.3. Event content changes

When event information changes:

- Determine whether prepared resources remain valid.
- Replace obsolete resources when necessary.
- Avoid unnecessary regeneration.

## 7. Offline and Interrupted Execution

Events requiring offline execution should have their necessary resources prepared before their scheduled execution time.

When required resources are unavailable, apply the approved fallback behavior.

When the application or device resumes after an interruption:

- Reevaluate applicable pending events.
- Restore necessary future execution schedules.
- Prevent duplicate execution.
- Do not automatically deliver obsolete reminders merely because their original execution was missed.

The exact missed-event policy must be defined according to the event's business requirements.

## 8. Behavior Scenarios

### Scenario 1 — Notification-only reminder

Given a Daily Event requires a notification but no spoken content,

When its reminder time arrives,

Then execution displays the notification without generating unnecessary audio.

### Scenario 2 — Prepared spoken reminder

Given a Daily Event requires spoken delivery,

And its audio has been prepared,

When its execution time arrives,

Then execution uses the prepared audio.

### Scenario 3 — Offline Morning Brief

Given Morning Brief has been prepared locally,

When its scheduled time arrives without network connectivity,

Then execution delivers the available prepared content.

### Scenario 4 — Rescheduled event

Given an event was originally scheduled for 3 PM,

And the user reschedules it to 5 PM,

When the obsolete 3 PM trigger occurs,

Then execution rejects that trigger.

The event remains eligible for execution at its updated time.

### Scenario 5 — Cancelled event

Given a Daily Event has been cancelled,

When an existing execution trigger occurs,

Then execution performs no obsolete delivery.

### Scenario 6 — Duplicate trigger

Given an automatic execution has already succeeded,

When another trigger occurs for the same execution occurrence,

Then the automatic behavior is not repeated.

### Scenario 7 — Missed event

Given the device was unavailable at the scheduled execution time,

When the application becomes available again,

Then execution evaluates the event's current eligibility rather than automatically delivering the expired reminder.

### Scenario 8 — Reminder delivery and activity completion

Given the user has a scheduled exercise activity,

When its reminder is successfully delivered,

Then the reminder execution is recorded as successful.

The actual exercise activity is not automatically considered completed solely because the reminder was delivered.

### Scenario 9 — Explicit replay

Given Morning Brief has already been delivered,

When the user explicitly requests to listen to it again,

Then supported replay behavior may deliver the content without repeating the original automatic execution.

## 9. Expected Outcomes

- Applicable Daily Events are executed at appropriate times.
- Execution reflects the latest accepted event information.
- Obsolete and duplicate automatic executions are prevented.
- Prepared resources are used when appropriate.
- Delivery and activity outcomes remain distinguishable.
- Execution remains reliable under supported offline conditions.

## 10. Design Considerations

Daily Event Execution represents a shared business responsibility across scheduled activities, reminders, Morning Brief and Evening Summary.

The workflow should remain independent of unnecessary feature-specific execution boundaries.

The following require further design review:

- Event execution and activity status models.
- Execution eligibility and expiration rules.
- Offline requirements for each event type.
- Resource preparation and invalidation.
- Delivery preferences and fallback behavior.
- Concurrent execution and interruption handling.
- Synchronization between devices and authoritative event information.

Platform-specific scheduling, background processing, audio playback and notification mechanisms are deferred to Technical Design.
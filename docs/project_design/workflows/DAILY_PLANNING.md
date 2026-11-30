# Daily Planning Workflow

## 1. Purpose

Organize the user's daily activities according to their personal context, commitments, preferences and current circumstances.

The workflow supports automatic daily plan generation and subsequent adjustments throughout the day.

Butler is responsible for maintaining a practical daily plan while respecting the user's authority and existing commitments.

## 2. Triggers

Daily planning may be initiated by:

- Automatic nightly planning.
- Natural interaction requiring changes to Daily Events.
- Direct user modifications to Daily Events.
- Changes to personal context affecting scheduled activities.

These triggers represent different planning scenarios and do not necessarily require independent processing workflows.

## 3. Required Information

Depending on the scenario, Butler considers:

- Current local date and time.
- Target planning date.
- Relevant personal context.
- Preferences and routines.
- Fixed and flexible commitments.
- Temporary circumstances.
- Existing Daily Events.
- Previous user adjustments and cancellations.
- Relevant recent conversations.

## 4. Automatic Daily Plan Generation

### 4.1. Determine the planning date

Determine the appropriate upcoming planning date using the user's local date and time.

Check whether a daily plan already exists for that date.

Do not unnecessarily regenerate an existing plan.

### 4.2. Evaluate personal context

Identify personal context applicable to the target date.

Consider:

- Regular routines.
- Workdays and days off.
- One-time commitments.
- Recurring commitments.
- Temporary exceptions.
- Relevant personal circumstances.

Future context must remain available even when it is not yet applicable.

Expired or obsolete context may be maintained according to the Personal Context specification.

### 4.3. Organize activities

Determine appropriate activities for the target date.

- Include applicable fixed commitments.
- Include relevant routines.
- Apply temporary exceptions.
- Arrange flexible activities around existing commitments.
- Consider the user's preferences and circumstances.
- Include Morning Brief and Evening Summary according to their respective specifications.

Avoid unnecessary activities and unrealistic scheduling.

### 4.4. Resolve scheduling conflicts

Respect fixed commitments and explicit user requirements.

Resolve conflicts between flexible activities independently when reasonable.

Do not silently move or cancel protected commitments.

When a conflict cannot reasonably be resolved, preserve the affected commitments and identify the unresolved conflict.

### 4.5. Persist the daily plan

Save the resulting Daily Events.

Preserve existing user adjustments and cancellations when applicable.

Make the resulting events available for viewing, modification and execution.

User confirmation is not required for automatic nightly planning.

## 5. Maintaining an Existing Daily Plan

### 5.1. Identify the requested change

Determine whether the user intends to:

- Add an activity.
- Reschedule an activity.
- Cancel an activity.
- Restore a cancelled activity.
- Rearrange multiple activities.
- Modify an underlying routine or commitment.

### 5.2. Determine the affected scope

Distinguish changes affecting:

- A single Daily Event.
- Multiple Daily Events.
- An underlying personal context record.
- Future occurrences of a recurring activity.

Do not modify unrelated information.

### 5.3. Evaluate the current plan

Consider the remaining activities, scheduling constraints and relevant personal circumstances.

Determine whether additional adjustments are necessary.

Resolve flexible scheduling conflicts independently when appropriate.

### 5.4. Apply changes

Persist the required modifications.

Preserve unaffected events and explicit user decisions.

Ensure subsequent event execution reflects the latest accepted changes.

### 5.5. Communicate the outcome

When the change originates from natural interaction, communicate the relevant result to the user.

Do not claim that a modification succeeded before it has been successfully applied.

Direct user modifications do not necessarily require a Butler response.

## 6. Behavior Scenarios

### Scenario 1 — Normal nightly planning

Given the user has regular workday routines and tomorrow is a workday,

When nightly planning occurs,

Then Butler generates tomorrow's plan using the applicable routines and commitments without requesting confirmation.

### Scenario 2 — Temporary exception

Given the user normally wakes up at 6 AM,

And the user requests to wake up at 8 AM tomorrow,

When tomorrow's plan is generated,

Then the temporary exception takes precedence without changing the regular wake-up preference.

### Scenario 3 — Flexible scheduling conflict

Given the user is scheduled to work until 6 PM,

When the user requests to buy groceries during the afternoon with flexible timing,

Then Butler may arrange grocery shopping after work.

### Scenario 4 — Fixed scheduling conflict

Given the user has a fixed appointment at 3 PM,

When another fixed commitment is requested for the same time,

Then Butler identifies the conflict without silently replacing the existing appointment.

### Scenario 5 — Single occurrence cancellation

Given the user has a recurring gym commitment,

When the user cancels today's gym session,

Then today's Daily Event is cancelled without removing the recurring commitment.

### Scenario 6 — Permanent routine adjustment

Given the user normally exercises at 6 AM,

When the user requests to exercise at 7 AM from now on,

Then Butler updates the underlying routine and applicable Daily Events.

### Scenario 7 — Repeated planning trigger

Given a daily plan already exists,

When another automatic planning trigger occurs for the same date,

Then Butler does not create duplicate events or restore cancelled activities.

## 7. Expected Outcomes

- An appropriate daily plan exists for the target date.
- Daily Events reflect applicable personal context.
- User adjustments and cancellations are preserved.
- Scheduling conflicts are handled appropriately.
- Subsequent event execution uses the latest Daily Event information.

## 8. Design Considerations

Daily planning shares context evaluation, decision-making and data maintenance responsibilities with Natural Interaction.

The workflow describes business behavior rather than requiring a separate intelligent processing engine.

Technical scheduling, synchronization, persistence and concurrency mechanisms are deferred to Technical Design.

The exact nightly planning trigger and unresolved conflict handling require further review.
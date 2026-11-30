# Implementation roadmap

Fresh V2 implementation in backend_v2 and client_v2; V1 remains untouched. Retain useful V1 behavior, not its architecture. Each specification owns UI and interactions, business rules, technical constraints and acceptance. Product/feature/workflow docs remain authoritative; reconcile conflicts before coding.

- [Authentication](01_AUTHENTICATION.md)
- [User Settings](02_USER_SETTINGS.md)
- [Natural Interaction](03_NATURAL_INTERACTION.md)
- [Personal Context](04_PERSONAL_CONTEXT.md)
- [Daily Event Management](05_DAILY_EVENT_MANAGEMENT.md)
- [Butler Task Fulfillment](06_BUTLER_TASK_FULFILLMENT.md)
- [Automatic Daily Planning](07_AUTOMATIC_DAILY_PLANNING.md)
- [Event Execution](08_EVENT_EXECUTION.md)
- [Morning Brief](09_MORNING_BRIEF.md)
- [Evening Summary](10_EVENING_SUMMARY.md)
- [Home Screen Widget](11_HOME_SCREEN_WIDGET.md)

Milestone 1: identity, settings essentials, interaction and context. Milestone 2: event management and task fulfillment. Milestone 3: planning, execution, briefings and widget. Stage settings/audio controls with their actual capabilities. Agent interprets, plans, obtains approval, implements and verifies. No speculative placeholders.

Open decisions: timeline first visibility and sort anchor, completion timing without duration, achievable-type conversion, exact notification alert policy, initial planning timing, provider and multi-device policy. Do not silently decide these.

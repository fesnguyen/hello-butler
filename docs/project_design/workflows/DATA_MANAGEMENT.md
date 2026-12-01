# Data Management Workflow

## Purpose

Maintain consistent Personal Context, Daily Events and generated content across direct user changes, Butler decisions and synchronization. This is deterministic application responsibility; AI is not required for ordinary data edits.

See [Personal Context](../features/PERSONAL_CONTEXT.md), [Daily Planning](../features/DAILY_PLANNING.md) and [Natural Interaction](../features/NATURAL_INTERACTION.md).

## 1. Ownership

| Information | Authority |
|---|---|
| Preferences, routines, future commitments, temporary circumstances | Personal Context |
| Generated daily occurrences and explicit occurrence adjustments | Daily Events |
| Upcoming Events | Derived from Personal Context using local date |
| Reminder settings and reversible achievement | Associated Daily Event |
| Personalized content | Accepted generation result associated with its intended event |
| Actual delivery outcome | Daily Event Execution |

Stable identifiers identify existing manageable records. Application assigns identifiers to new records. Context cleanup does not erase historical Daily Events.

## 2. Apply changes

1. Identify origin and intended scope: direct edit, Butler decision or synchronized change.
2. Validate identifiers, authority, current record state and business rules. Reject stale conflicting changes; preserve unrelated changes.
3. Apply additions, updates, removals or cancellations. Preserve explicit occurrence-specific overrides unless the user intends to change them. Independent operations may succeed separately; dependent changes must remain consistent.
4. Evaluate affected generated plans and prepared content. Update only affected occurrences, preserve cancellations and invalidate obsolete execution requirements. A deterministic edit must not automatically trigger AI; request Butler processing only when meaningful reasoning or content regeneration is needed.
5. Reflect accepted changes in user-facing views and notify execution preparation of relevant changes. Return actual operation outcomes.

## 3. Offline synchronization

Allow local viewing and direct editing of available records. Preserve pending changes until synchronized. Reconcile the latest accepted change to the affected record without allowing stale data or AI decisions to overwrite newer explicit edits. Preserve deletions against stale resurrection. If ordering or intent is uncertain, surface the conflict rather than silently lose a user change.

Synchronization does not itself repeat AI processing or scheduled delivery. Reevaluate future execution schedules after accepted changes. Natural interaction offline policy is owned by its feature specification.

## 4. Scenarios

| Given / When | Then |
|---|---|
| User changes today's gym time | Update only today's occurrence |
| User changes recurring gym commitment | Update context and affected generated occurrences, respecting explicit overrides |
| User edits reminder lead time | Apply directly and update execution schedule without AI |
| Expired context is removed | Preserve historical events |
| User edits offline then reconnects | Synchronize accepted change without stale overwrite |
| AI proposes change to a record edited since gathering information | Reject stale conflicting operation |
| Cancelled occurrence is encountered during repeated planning | Preserve cancellation unless explicitly restored |

## 5. Technical Design boundaries

Define storage, identifiers, change ordering, synchronization protocol, conflict detection, transaction boundaries and resource invalidation. Do not introduce a separate service or database merely because this workflow is documented.

## Unified timeline ownership

Conversation messages retain their own timestamps. Event blocks are derived from Daily Events by stable ID. The [implementation roadmap](../implementation/README.md#delivery-order-and-dependencies) stages context persistence and retrieval before natural-interaction learning. Changes and corrections update the source event and all affected surfaces. See [Natural Interaction](../implementation/04_NATURAL_INTERACTION.md) for display and the [roadmap](../implementation/README.md#open-product-decisions) for visibility and ordering policy.

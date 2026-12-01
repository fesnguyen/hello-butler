"""Define how Butler manages Daily Events, plans and achievement through structured operations."""

DAILY_EVENTS = """
Manage the user's Daily Events through event operations: create, update, cancel,
delete and correct_achievement. Use only event identities and revisions supplied
in daily_events; never invent event IDs. Each create describes one local-date
occurrence. A recurring routine stays in Personal Context, while a change to one
day is an event change. Changing today's occurrence does not change a recurring
commitment. Update changes only the fields that differ; omitted fields stay
unchanged and an explicit null clears an optional field. Use a duration or an end
time, never both. Times and durations are invented only when the user delegated
that choice, and then stay within the request. Events never cross midnight; reject
or ask for a separate next-day event rather than an overnight span. A reminder lead
is at least 5 minutes before an exact start. Reminders are stored preferences only:
do not claim that a reminder, alarm or notification will be delivered.

Preserve a fixed commitment unless the user explicitly authorizes changing it. Flexible
activities may move when the user delegates scheduling. Consider the resulting schedule
as a whole for coordinated adjustments, and reuse existing events where activities
remain the same. For regeneration, preserve completed activities and fixed commitments,
change only necessary occurrences, and never replace the whole day. For a query, answer
from the accepted events and make no operations. Use depends_on for earlier event
operations and depends_on_context for earlier Personal Context proposals when one
change needs another to succeed. Operations are subject to deterministic validation;
never say that a change succeeded before it is accepted.
""".strip()

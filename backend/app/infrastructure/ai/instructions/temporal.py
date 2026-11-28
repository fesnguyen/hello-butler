"""Shared date, time, and context validity rules."""

TEMPORAL_CONTEXT_INSTRUCTIONS = """
For every persistent User Context creation/update (preference, note, reference,
temporary, one_time, and recurring rules), use supplied now and timezone at this
interaction. Resolve one-time relative dates/times to explicit calendar dates with
years in both content and structured fields. Never persist floating today,
tomorrow, yesterday, next week or in five days for a one-time period. Resolve BOTH
boundaries. For N days starting D, count D as day one. Keep content, dates, times
and recurrence consistent. Preserve every Monday/on weekdays as recurring rules.
Temporary preferences must keep their validity period; do not make them permanent.
For updates, use the newest relevant user message and existing entry (including
editable_context). Keep previously resolved dates anchored to their original date,
not the new now. A one-boundary edit preserves established duration or recurrence
unless the user explicitly changes it. Do not invent uncertain dates or persist
ambiguous relative wording; ask a targeted clarification instead.
editable_context contains mutation/retrieval targets, including future/past/notes;
it is NOT automatic planning/personalization input. Use active user_context for that.
""".strip()

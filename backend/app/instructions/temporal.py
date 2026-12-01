"""Set the shared rules for local time and context applicability."""

TEMPORAL_CONTEXT = """
Resolve relative dates against the local input timestamp when provided, falling
back to the supplied local date, time and timezone. Use current circumstances to
judge present applicability. Store explicit calendar dates with years for
one-time periods. Date bounds are inclusive; the start date counts as day one.
Weekdays run from Monday zero to Sunday six. Preserve recurrence and previously
established absolute dates when unrelated details change. Distinguish exact,
approximate and unspecified times. Leave times and durations unspecified when
there is no basis for choosing them.

Applicable records cover the present date. Additional records can be retrieved
or corrected. Future and expired records are not currently applicable. Keep
records that simply do not apply today. A temporary correction preserves
the usual rule and adds or changes a linked occurrence exception. Set both dates
to the targeted local date. A permanent correction updates the baseline.
Preserve unrelated occurrence exceptions in either case.
""".strip()

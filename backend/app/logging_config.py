"""Centralized logging configuration and diagnostic utilities.

Responsibilities:
- Configure logging levels, handlers and appearance globally.
- Propagate correlation identifiers across asynchronous operations.
- Format diagnostic metadata consistently.
- Extract safe exception and provider failure information.

Application modules decide what to log.
This module controls how logs are presented.
"""

import logging
import os
import re
import shutil
import sys
import textwrap
import traceback
from collections.abc import Mapping
from contextvars import ContextVar, Token
from pathlib import Path
from types import MappingProxyType
from typing import Literal

from uvicorn.logging import DefaultFormatter


# ============================================================
# Logging configuration
# ============================================================

LogLevel = Literal["DEBUG", "INFO", "WARNING", "ERROR", "CRITICAL"]

APP_LOGGER = "app"

# Application DEBUG must not enable verbose third-party logging.
# External libraries may expose sensitive request or SQL payloads.
QUIET_LIBRARY_LOGGERS = (
    "httpx",
    "httpcore",
    "openai",
    "sqlalchemy.engine",
    "uvicorn.access",
    "langgraph",
)

MAX_FIELD_LENGTH = 120
MIN_TERMINAL_WIDTH = 40
DEFAULT_TERMINAL_WIDTH = 120
CONTINUATION_INDENT = "    "

# Restrict provider diagnostic codes to bounded token-like values.
_SAFE_CODE = re.compile(r"[A-Za-z0-9_.:-]{1,80}")

# Remove terminal control characters from diagnostic values.
_CONTROL_CHARACTERS = re.compile(r"[\x00-\x1f\x7f-\x9f]")

# Restrict exception locations to actual application source files.
APP_SOURCE_ROOT = Path(__file__).resolve().parent


# ============================================================
# Business correlation context
# ============================================================

# ContextVar isolates correlation identifiers between concurrent
# asynchronous operations.
#
# Request A and Request B can execute simultaneously without
# overwriting each other's identifiers.
#
# MappingProxyType prevents accidental mutation of mappings
# inherited by child tasks.
_correlation: ContextVar[Mapping[str, str]] = ContextVar(
    "diagnostic_correlation",
    default=MappingProxyType({}),
)


# ============================================================
# Development console formatter
# ============================================================

class DevelopmentFormatter(DefaultFormatter):
    """Render colored, readable logs within the current terminal width.

    Used for interactive development consoles. Production and redirected
    output continue using the standard single-line formatter.
    """

    def __init__(self) -> None:
        super().__init__(
            fmt=(
                "%(asctime)s.%(msecs)03d "
                "%(levelprefix)s "
                "[%(name)s:%(lineno)d]\n"
                "%(message)s"
            ),
            datefmt="%H:%M:%S",
            use_colors=True,
        )

    def formatMessage(self, record: logging.LogRecord) -> str:
        """Wrap message content before applying Uvicorn severity colors."""

        # 1. Copy the record so presentation changes do not affect
        # other handlers that may consume the same record.
        formatted_record = logging.makeLogRecord(
            record.__dict__.copy()
        )

        # 2. Read terminal width for each record so resizing the
        # development terminal does not require restarting the server.
        terminal_width = max(
            MIN_TERMINAL_WIDTH,
            shutil.get_terminal_size(
                fallback=(DEFAULT_TERMINAL_WIDTH, 24)
            ).columns,
        )

        # 3. Wrap message content before adding ANSI color sequences.
        # Otherwise, invisible color codes would affect width calculation.
        wrapper = textwrap.TextWrapper(
            width=terminal_width,
            initial_indent=CONTINUATION_INDENT,
            subsequent_indent=CONTINUATION_INDENT,
            break_long_words=True,
            break_on_hyphens=False,
        )

        message = formatted_record.getMessage()

        formatted_record.message = "\n".join(
            wrapper.fill(line) if line else ""
            for line in message.splitlines()
        )

        # 4. Delegate timestamp, severity coloring and header
        # presentation to Uvicorn's existing formatter.
        return super().formatMessage(formatted_record)


# ============================================================
# Global logging initialization
# ============================================================

def configure_logging(
    level: LogLevel,
    development: bool = True,
) -> logging.Logger:
    """Initialize process-wide logging during application startup.

    Interactive development uses colored and wrapped output.
    Production and redirected output use plain single-line logs.
    """

    # 1. Select the presentation format.
    #
    # isatty() prevents ANSI colors from appearing in redirected
    # output, log files and non-interactive environments.
    handler = logging.StreamHandler(sys.stdout)

    if development and sys.stdout.isatty():
        handler.setFormatter(DevelopmentFormatter())
    else:
        handler.setFormatter(
            logging.Formatter(
                "%(asctime)s %(levelname)s "
                "%(name)s %(message)s",
                datefmt="%Y-%m-%dT%H:%M:%S",
            )
        )

    # 2. Install one shared root handler.
    #
    # Replacing existing handlers prevents duplicate root handlers
    # when logging is configured more than once.
    root = logging.getLogger()
    root.handlers = [handler]
    root.setLevel(logging.WARNING)

    # 3. Restrict sensitive third-party logging independently
    # of the configured application logging level.
    for name in QUIET_LIBRARY_LOGGERS:
        logging.getLogger(name).setLevel(logging.WARNING)

    # 4. Configure Hello Butler's logger hierarchy.
    #
    # Child loggers such as app.openai_provider inherit this level.
    # Accepted records propagate to the root handler without being
    # filtered again by the root logger's WARNING level.
    app_logger = logging.getLogger(APP_LOGGER)
    app_logger.setLevel(getattr(logging, level))

    # 5. Route Python runtime warnings through the logging system.
    logging.captureWarnings(True)

    return app_logger


# ============================================================
# Correlation lifecycle
# ============================================================

def bind_correlation(
    **fields: str | None,
) -> Token[Mapping[str, str]]:
    """Attach business identifiers to an operation and its nested calls.

    Returns a token used to restore the previous correlation context.
    """

    # Preserve existing identifiers when entering nested operations.
    # New non-null values override matching existing identifiers.
    merged = {
        **_correlation.get(),
        **{
            key: value
            for key, value in fields.items()
            if value is not None
        },
    }

    # Create a new immutable mapping instead of modifying a mapping
    # potentially shared with another asynchronous context.
    return _correlation.set(MappingProxyType(merged))


def reset_correlation(
    token: Token[Mapping[str, str]],
) -> None:
    """Restore the correlation context after an operation finishes.

    Call from a finally block so context is restored even when
    processing fails or is cancelled.
    """

    _correlation.reset(token)


# ============================================================
# Diagnostic formatting
# ============================================================

def diagnostic_fields(**fields: object) -> str:
    """Build consistent diagnostic metadata for application log entries.

    Automatically includes inherited business correlation identifiers,
    allowing nested operations to be traced without passing IDs manually.
    """

    # 1. Combine inherited correlation identifiers with operation-specific
    # metadata. Explicit fields override inherited values.
    merged: dict[str, object] = {
        **_correlation.get(),
        **fields,
    }

    # 2. Omit unavailable values and normalize remaining values.
    #
    # IMPORTANT:
    # Callers must supply only approved diagnostic metadata.
    # Sanitization and length limiting do not detect secrets.
    #
    # Keep this output on one line. The development formatter owns
    # terminal wrapping, while production retains the original format.
    return " ".join(
        f"{key}={_safe_value(value)}"
        for key, value in merged.items()
        if value is not None
    )


def _safe_value(value: object) -> str:
    """Normalize and bound diagnostic values before logging.

    Prevents multiline values and terminal control characters from
    interfering with console presentation.
    """

    # 1. Collapse whitespace, including newlines and tabs.
    text = " ".join(str(value).split())

    # 2. Remove remaining terminal control characters.
    text = _CONTROL_CHARACTERS.sub("", text)

    # 3. Bound individual values to keep diagnostics manageable.
    #
    # This is not a secret-redaction mechanism. Sensitive payloads
    # must never be passed to diagnostic_fields().
    if len(text) > MAX_FIELD_LENGTH:
        return text[:MAX_FIELD_LENGTH] + "..."

    return text


# ============================================================
# Exception and provider diagnostics
# ============================================================

def exception_location(exc: BaseException) -> str:
    """Identify the innermost application source location of a failure.

    Returns file, line and function without exposing exception messages,
    source-line contents or stack-frame local variables.
    """

    # 1. Keep only traceback frames belonging to application source.
    #
    # Path containment avoids accidentally matching unrelated
    # directories or dependencies with similar path prefixes.
    frames = [
        frame
        for frame in traceback.extract_tb(exc.__traceback__)
        if Path(frame.filename)
        .resolve()
        .is_relative_to(APP_SOURCE_ROOT)
    ]

    # 2. Return a stable fallback when no application frame exists.
    if not frames:
        return "external"

    # 3. Select the innermost application frame, closest to the failure.
    frame = frames[-1]

    return (
        f"{os.path.basename(frame.filename)}:"
        f"{frame.lineno}:"
        f"{frame.name}"
    )


def provider_code(value: object) -> str | None:
    """Accept bounded, code-like provider diagnostic metadata.

    Used for provider error codes and parameter names.
    Rejects arbitrary provider text that does not match the token pattern.
    """

    if not isinstance(value, str):
        return None

    # fullmatch() requires the entire value to satisfy the pattern,
    # including rejecting unexpected trailing characters.
    if not _SAFE_CODE.fullmatch(value):
        return None

    return value
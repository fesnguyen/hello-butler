"""Process logging setup, business correlation context and safe diagnostic formatting.

Application loggers use LOG_LEVEL; third-party libraries stay at WARNING so their DEBUG output
cannot expose request bodies, SQL parameters or provider payloads. Call sites pass only
identifiers, enum-like reason codes, counts and durations to diagnostic_fields.
"""

import logging
import os
import re
import sys
import traceback
from collections.abc import Mapping
from contextvars import ContextVar, Token
from types import MappingProxyType
from typing import Literal

LogLevel = Literal["DEBUG", "INFO", "WARNING", "ERROR", "CRITICAL"]

APP_LOGGER = "app"
# Libraries whose DEBUG/INFO output may include request bodies, SQL parameters or access paths.
QUIET_LIBRARY_LOGGERS = (
    "httpx",
    "httpcore",
    "openai",
    "sqlalchemy.engine",
    "uvicorn.access",
    "langgraph",
)
MAX_FIELD_LENGTH = 120
_SAFE_CODE = re.compile(r"^[A-Za-z0-9_.:-]{1,80}$")
_correlation: ContextVar[Mapping[str, str]] = ContextVar(
    "diagnostic_correlation", default=MappingProxyType({})
)


def configure_logging(level: LogLevel) -> logging.Logger:
    """Install one stdout handler, applying LOG_LEVEL only to Hello Butler loggers."""
    handler = logging.StreamHandler(sys.stdout)
    handler.setFormatter(
        logging.Formatter(
            "%(asctime)s %(levelname)s %(name)s %(message)s", datefmt="%Y-%m-%dT%H:%M:%S"
        )
    )
    root = logging.getLogger()
    root.handlers = [handler]
    root.setLevel(logging.WARNING)
    for name in QUIET_LIBRARY_LOGGERS:
        logging.getLogger(name).setLevel(logging.WARNING)
    app_logger = logging.getLogger(APP_LOGGER)
    app_logger.setLevel(getattr(logging, level))
    logging.captureWarnings(True)
    return app_logger


def bind_correlation(**fields: str | None) -> Token[Mapping[str, str]]:
    """Attach business identifiers to the current task; asyncio tasks copy this context."""
    merged = {**_correlation.get(), **{k: v for k, v in fields.items() if v is not None}}
    return _correlation.set(MappingProxyType(merged))


def reset_correlation(token: Token[Mapping[str, str]]) -> None:
    """Restore the correlation context that existed before bind_correlation."""
    _correlation.reset(token)


def diagnostic_fields(**fields: object) -> str:
    """Format identifiers and bounded values as key=value pairs, adding the bound correlation."""
    merged: dict[str, object] = {**_correlation.get(), **fields}
    return " ".join(
        f"{key}={_safe_value(value)}" for key, value in merged.items() if value is not None
    )


def exception_location(exc: BaseException) -> str:
    """Name the innermost Hello Butler source frame without locals or the exception message."""
    app_root = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
    frames = [
        frame
        for frame in traceback.extract_tb(exc.__traceback__)
        if os.path.abspath(frame.filename).startswith(app_root)
    ]
    if not frames:
        return "external"
    frame = frames[-1]
    return f"{os.path.basename(frame.filename)}:{frame.lineno}:{frame.name}"


def _safe_value(value: object) -> str:
    """Collapse whitespace and bound each value so stray payload text cannot span log records."""
    text = " ".join(str(value).split())
    if len(text) > MAX_FIELD_LENGTH:
        return text[:MAX_FIELD_LENGTH] + "..."
    return text


def provider_code(value: object) -> str | None:
    """Accept only stable provider code tokens; any other provider text is discarded."""
    return value if isinstance(value, str) and _SAFE_CODE.match(value) else None

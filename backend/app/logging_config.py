"""Centralized backend logging and safe structured diagnostic fields."""

import logging
import sys
from collections.abc import Mapping
from typing import Literal

LogLevel = Literal["DEBUG", "INFO", "WARNING", "ERROR", "CRITICAL"]


def configure_logging(level: LogLevel) -> logging.Logger:
    """Configure process logging once with stable component names and timestamps."""
    logging.basicConfig(
        level=getattr(logging, level),
        format="%(asctime)s %(levelname)s %(name)s %(message)s",
        datefmt="%Y-%m-%dT%H:%M:%S",
        stream=sys.stdout,
        force=True,
    )
    logging.captureWarnings(True)
    return logging.getLogger("app")


def diagnostic_fields(**fields: object) -> str:
    """Format an allowlisted set of values for stable, grep-friendly diagnostics."""
    allowed: Mapping[str, object] = fields
    return " ".join(f"{key}={value}" for key, value in allowed.items() if value is not None)

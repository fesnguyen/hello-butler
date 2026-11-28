from __future__ import annotations

from sqlalchemy.ext.asyncio import AsyncSession

from app.application.butler.contracts import ButlerResult
from app.application.butler.state import ButlerState
from app.infrastructure.db.models import ButlerActionReceiptModel, ButlerRequestModel


class ButlerRequestCancelled(RuntimeError):
    """A durable request stopped before this graph boundary."""


async def require_active_request(
    session: AsyncSession, state: ButlerState, *, lock: bool = False
) -> ButlerRequestModel | None:
    """Check tracked requests, locking the row until commit for durable side effects."""
    request_id = state.get("request_id")
    if request_id is None:
        return None
    request = await session.get(
        ButlerRequestModel, request_id, with_for_update=lock, populate_existing=lock
    )
    if request is None or request.user_id != state["user_id"] or request.status != "processing":
        raise ButlerRequestCancelled("Butler request is no longer processing")
    return request


async def prior_action_result(session: AsyncSession, state: ButlerState) -> ButlerResult | None:
    request_id = state.get("request_id")
    if request_id is None:
        return None
    await require_active_request(session, state)
    receipt = await session.get(ButlerActionReceiptModel, request_id)
    return ButlerResult.model_validate(receipt.result) if receipt else None


async def save_action_result(
    session: AsyncSession, state: ButlerState, result: ButlerResult
) -> None:
    """Serialize the mutation commit against cancellation before saving its receipt."""
    request = await require_active_request(session, state, lock=True)
    if request is not None:
        session.add(
            ButlerActionReceiptModel(
                request_id=request.id,
                result=result.model_dump(mode="json"),
            )
        )

"""HTTP endpoint for advisory procurement recommendations (Prompt 20)."""
from fastapi import APIRouter, Depends

from app.core.security import require_api_key
from app.procurement.capi import run_capi
from app.procurement.explanations import build_explanations
from app.schemas.explanations import ProcurementExplanationRequest
from app.schemas.procurement import CAPIRequest, CAPIResponse

router = APIRouter(
    prefix="/procurement", tags=["procurement"], dependencies=[Depends(require_api_key)]
)


@router.post("/recommendations", response_model=CAPIResponse)
def procurement_recommendations(request: CAPIRequest) -> CAPIResponse:
    """Return purchase recommendations without placing or persisting orders."""
    return run_capi(request)


@router.post("/explanations")
def procurement_explanations(request: ProcurementExplanationRequest) -> list[dict]:
    """Explain supplied procurement recommendations without changing them."""
    return build_explanations(request.items, as_of=request.as_of)

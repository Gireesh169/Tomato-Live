from typing import Any, Dict, List, Optional
from pydantic import BaseModel, Field


class ComposeRequest(BaseModel):
    question: str = Field(..., min_length=3, max_length=500)
    intent: str = Field(..., pattern="^(WHERE_IS_MY_ORDER|WHY_IS_MY_ORDER_LATE|UNSUPPORTED)$")
    evidence: Dict[str, Any]
    traceId: Optional[str] = ""


class ComposeResponse(BaseModel):
    available: bool
    answer: Optional[str] = None
    provider: str
    grounded: bool
    reasons: List[str] = []

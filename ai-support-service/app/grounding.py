import json
import re
from typing import Any, Dict, List, Tuple

INVENTED_ETA_PATTERN = re.compile(
    r"(\b\d{1,3}\s*(min|mins|minute|minutes)\b.*\b(eta|arrive|arrival|away)\b)"
    r"|(\b(eta|arrive|arrival|away)\b.*\b\d{1,3}\s*(min|mins|minute|minutes)\b)",
    re.IGNORECASE,
)

SYSTEM_PROMPT = (
    "You are Tomato Live customer support. Answer ONLY using the JSON evidence supplied. "
    "Never invent delivery status, ETAs, rider locations, or delay reasons. "
    "If any fact is unavailable, explicitly say it is unavailable."
)


def build_user_prompt(question: str, intent: str, evidence: Dict[str, Any]) -> str:
    return (
        f"Intent: {intent}\n"
        f"Customer question: {question}\n"
        f"Authorized tool evidence:\n{json.dumps(evidence, sort_keys=True)}"
    )


def verify_grounding(answer: str, evidence: Dict[str, Any]) -> Tuple[bool, List[str]]:
    reasons: List[str] = []
    if not answer or not answer.strip():
        return False, ["empty_answer"]

    lower = answer.lower()
    order_status = (evidence.get("orderStatus") or {}).get("status", "")
    eta_status = (evidence.get("eta") or {}).get("status", "UNAVAILABLE")
    delay_cause = (evidence.get("delayEvidence") or {}).get("cause", "UNKNOWN")
    location_available = bool((evidence.get("riderLocation") or {}).get("available", False))

    if order_status != "DELIVERED" and ("has been delivered" in lower or "was delivered" in lower):
        reasons.append("fabricated_delivered_claim")

    if eta_status != "AVAILABLE" and INVENTED_ETA_PATTERN.search(lower):
        reasons.append("fabricated_eta_minutes")

    if delay_cause != "ROUTE_CONGESTION" and ("heavy traffic" in lower or "traffic jam" in lower):
        reasons.append("fabricated_traffic_delay")

    if not location_available and ("rider is currently at" in lower or "currently located at" in lower):
        reasons.append("fabricated_rider_location")

    return len(reasons) == 0, reasons

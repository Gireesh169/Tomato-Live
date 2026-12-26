import unittest
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

from app.grounding import verify_grounding


class GroundingValidatorTests(unittest.TestCase):
    def test_accepts_grounded_answer(self):
        evidence = {
            "orderStatus": {"status": "PREPARING"},
            "eta": {"status": "UNAVAILABLE"},
            "riderLocation": {"available": False},
            "delayEvidence": {"cause": "RESTAURANT_PREPARATION_DELAY"},
        }
        grounded, reasons = verify_grounding(
            "Your order is currently PREPARING. ETA and live rider location are unavailable. "
            "The delay is classified as RESTAURANT_PREPARATION_DELAY.",
            evidence,
        )
        self.assertTrue(grounded)
        self.assertEqual(reasons, [])

    def test_rejects_fabricated_claims(self):
        evidence = {
            "orderStatus": {"status": "PREPARING"},
            "eta": {"status": "UNAVAILABLE"},
            "riderLocation": {"available": False},
            "delayEvidence": {"cause": "UNKNOWN"},
        }
        grounded, reasons = verify_grounding(
            "Your order has been delivered! Rider is currently at Main St after heavy traffic; ETA is 8 minutes.",
            evidence,
        )
        self.assertFalse(grounded)
        self.assertIn("fabricated_delivered_claim", reasons)
        self.assertIn("fabricated_eta_minutes", reasons)
        self.assertIn("fabricated_traffic_delay", reasons)
        self.assertIn("fabricated_rider_location", reasons)


if __name__ == "__main__":
    unittest.main()

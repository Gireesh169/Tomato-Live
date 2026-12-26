#!/usr/bin/env python3
"""
OPT-IN LOCAL-DEVELOPMENT-ONLY demo restaurant & menu seeder for Tomato Live.

Important:
- NEVER run against production.
- Not included in Flyway migrations or Spring Boot startup.
- Uses real authenticated API endpoints (/api/auth/login, /api/admin/restaurants,
  /api/restaurants/{id}/menu) so RBAC, validation, and audit logs execute normally.
- Phone and email are intentionally omitted (None) rather than fabricated.
- Coordinates are approximate Vijayawada city-area points strictly for local UI testing.

Usage:
    python3 scripts/seed_local_restaurants.py --base-url http://127.0.0.1:8080 --confirm-dev-seed
"""

import argparse
import getpass
import json
import os
import sys
import urllib.error
import urllib.request
from typing import Any, Dict, List, Optional

DEMO_RESTAURANTS: List[Dict[str, Any]] = [
    {
        "restaurant": {
            "name": "[DEMO] Benz Circle Spice Kitchen",
            "slug": "demo-benz-circle-spice-kitchen",
            "description": "Local dev demo South Indian & biryani menu (sample data).",
            "addressLine": "Near Benz Circle (Demo)",
            "city": "Vijayawada",
            "postalCode": "520010",
            "countryCode": "IN",
            "latitude": 16.4971,
            "longitude": 80.6531,
            "timezone": "Asia/Kolkata",
            "prepTimeMinutes": 25,
            "status": "ACTIVE",
            "acceptingOrders": True,
        },
        "menu": [
            {"name": "Andhra Chicken Biryani", "description": "Spiced rice with marinated chicken (demo)", "price": 240.00, "currency": "INR", "available": True},
            {"name": "Paneer Butter Masala", "description": "Creamy tomato gravy with cottage cheese (demo)", "price": 195.00, "currency": "INR", "available": True},
            {"name": "Gongura Mutton Curry", "description": "Traditional sorrel-leaf curry (demo)", "price": 320.00, "currency": "INR", "available": True},
            {"name": "Garlic Naan", "description": "Tandoor flatbread with garlic butter (demo)", "price": 45.00, "currency": "INR", "available": True},
        ],
    },
    {
        "restaurant": {
            "name": "[DEMO] MG Road Tiffin House",
            "slug": "demo-mg-road-tiffin-house",
            "description": "Local dev demo breakfast & tiffin menu (sample data).",
            "addressLine": "Near MG Road (Demo)",
            "city": "Vijayawada",
            "postalCode": "520002",
            "countryCode": "IN",
            "latitude": 16.5062,
            "longitude": 80.6480,
            "timezone": "Asia/Kolkata",
            "prepTimeMinutes": 15,
            "status": "ACTIVE",
            "acceptingOrders": True,
        },
        "menu": [
            {"name": "Ghee Karam Dosa", "description": "Crisp dosa with spicy podi and ghee (demo)", "price": 90.00, "currency": "INR", "available": True},
            {"name": "Pesarattu Upma", "description": "Green gram crepe stuffed with upma (demo)", "price": 85.00, "currency": "INR", "available": True},
            {"name": "Idli Sambar (3 pcs)", "description": "Steamed rice cakes with chutney and sambar (demo)", "price": 60.00, "currency": "INR", "available": True},
            {"name": "Filter Coffee", "description": "South Indian decoction coffee (demo)", "price": 35.00, "currency": "INR", "available": True},
        ],
    },
    {
        "restaurant": {
            "name": "[DEMO] Bhavanipuram Coastal Grill",
            "slug": "demo-bhavanipuram-coastal-grill",
            "description": "Local dev demo grill & seafood menu (sample data).",
            "addressLine": "Near Bhavanipuram (Demo)",
            "city": "Vijayawada",
            "postalCode": "520012",
            "countryCode": "IN",
            "latitude": 16.5260,
            "longitude": 80.5880,
            "timezone": "Asia/Kolkata",
            "prepTimeMinutes": 30,
            "status": "ACTIVE",
            "acceptingOrders": True,
        },
        "menu": [
            {"name": "Apollo Fish", "description": "Crispy spiced boneless fish bites (demo)", "price": 260.00, "currency": "INR", "available": True},
            {"name": "Royyala Iguru", "description": "Semi-dry coastal prawn fry (demo)", "price": 310.00, "currency": "INR", "available": True},
            {"name": "Veg Pulao", "description": "Fragrant basmati rice with vegetables (demo)", "price": 170.00, "currency": "INR", "available": True},
            {"name": "Mango Lassi", "description": "Chilled yogurt mango drink (demo)", "price": 75.00, "currency": "INR", "available": False},
        ],
    },
    {
        "restaurant": {
            "name": "[DEMO] Governorpet Bake & Cafe",
            "slug": "demo-governorpet-bake-cafe",
            "description": "Local dev demo paused restaurant — should stay hidden publicly.",
            "addressLine": "Near Governorpet (Demo)",
            "city": "Vijayawada",
            "postalCode": "520002",
            "countryCode": "IN",
            "latitude": 16.5125,
            "longitude": 80.6305,
            "timezone": "Asia/Kolkata",
            "prepTimeMinutes": 20,
            "status": "PAUSED",
            "acceptingOrders": False,
        },
        "menu": [
            {"name": "Chocolate Brownie", "description": "Warm walnut brownie (demo)", "price": 110.00, "currency": "INR", "available": True},
        ],
    },
]


def request_json(method: str, url: str, payload: Optional[Dict[str, Any]] = None, token: Optional[str] = None) -> tuple[int, Any]:
    headers = {"Accept": "application/json", "Content-Type": "application/json"}
    if token:
        headers["Authorization"] = f"Bearer {token}"
    data = json.dumps(payload).encode("utf-8") if payload is not None else None
    req = urllib.request.Request(url, data=data, headers=headers, method=method)
    try:
        with urllib.request.urlopen(req, timeout=15) as resp:
            raw = resp.read().decode("utf-8")
            return resp.status, json.loads(raw) if raw else None
    except urllib.error.HTTPError as exc:
        raw = exc.read().decode("utf-8", errors="replace")
        try:
            return exc.code, json.loads(raw)
        except json.JSONDecodeError:
            return exc.code, {"message": raw}


def main() -> int:
    parser = argparse.ArgumentParser(description="Seed local-dev demo Vijayawada restaurants via Admin API.")
    parser.add_argument("--base-url", default="http://127.0.0.1:8080")
    parser.add_argument("--confirm-dev-seed", action="store_true", help="Confirm inserting demo rows into local dev DB.")
    args = parser.parse_args()

    if not args.confirm_dev_seed:
        print("Aborted: pass --confirm-dev-seed to confirm seeding demo restaurants into your local dev database.", file=sys.stderr)
        return 2

    email = os.getenv("ADMIN_EMAIL") or input("Admin email: ").strip()
    password = os.getenv("ADMIN_PASSWORD") or getpass.getpass("Admin password: ")
    base_url = args.base_url.rstrip("/")

    status, auth = request_json("POST", f"{base_url}/api/auth/login", {"email": email, "password": password})
    if status != 200 or not isinstance(auth, dict) or not auth.get("accessToken"):
        print(f"Login failed (HTTP {status}): {auth}", file=sys.stderr)
        return 1
    if auth.get("user", {}).get("role") != "ADMIN":
        print("Refused: logged-in user does not have ADMIN role.", file=sys.stderr)
        return 1
    token = auth["accessToken"]

    for entry in DEMO_RESTAURANTS:
        rest_payload = entry["restaurant"]
        status, created = request_json("POST", f"{base_url}/api/admin/restaurants", rest_payload, token=token)
        if status == 409:
            print(f"Skipped (slug already exists): {rest_payload['name']}")
            continue
        if status != 201 or not isinstance(created, dict):
            print(f"Failed creating {rest_payload['name']} (HTTP {status}): {created}", file=sys.stderr)
            return 1
        rid = created["id"]
        print(f"Created restaurant: {created['name']} (status={created['status']}, id={rid})")

        for item in entry["menu"]:
            m_status, m_created = request_json("POST", f"{base_url}/api/restaurants/{rid}/menu", item, token=token)
            if m_status == 201:
                print(f"  + Added menu item: {m_created['name']} ({m_created['currency']} {m_created['price']})")
            else:
                print(f"  ! Failed menu item {item['name']} (HTTP {m_status}): {m_created}", file=sys.stderr)

    print("Done. Refresh http://127.0.0.1:5173/restaurants and http://127.0.0.1:5173/admin.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())

# Rider live route and delivery confirmation

## Rider navigation
- The rider dashboard now embeds a Leaflet map in each active assignment.
- The map displays the rider's current browser GPS position, restaurant pickup point, and customer drop-off point.
- Before pickup, the route target is the restaurant. After the assignment is PICKED_UP, the route target switches to the customer.
- Road geometry, distance, and duration are requested from the public OSRM demo endpoint. This is suitable for development/demo only; configure a hosted routing provider and suitable usage limits/SLA before production.
- OpenStreetMap provides the fallback external turn-by-turn navigation link.

## Delivery completion (no OTP)
- The rider explicitly confirms the customer handover through a browser confirmation prompt before the existing authenticated status endpoint is called.
- No OTP is generated or requested.
- This is rider self-attestation, not independent customer verification or proof-of-delivery evidence. For stronger auditability later, add a customer acknowledgement or optional photo/signature and persist the evidence server-side.
- The existing backend remains the authority for assignment ownership and legal order-state transitions.

## Manual verification
1. Sign in as an assigned rider and allow browser location access.
2. Go ONLINE and confirm the rider marker appears on the assignment map.
3. Confirm route target initially points to restaurant.
4. Confirm pickup; verify route target switches to customer.
5. Click Confirm Delivered and cancel once; order must remain unchanged.
6. Confirm again; verify the existing backend accepts the delivery transition and assignment appears in History.
7. Test GPS denied, missing coordinates, and routing-service failure.

Automated build/tests and live browser E2E still need to be run against the local services before merge.

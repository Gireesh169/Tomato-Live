# Interactive Delivery Map Integration (`MAP_INTEGRATION.md`)

**Date:** 2026-12-26

---

## 1. Architecture Overview

Tomato Live separates **map tile rendering** (browser) from **geocoding & coordinate validation** (Spring Boot backend):

```text
React CartPage
  └─ DeliveryMapPicker (Leaflet + React Leaflet, OSM-compatible tiles)
       ├─ Address search  ──► GET /api/maps/geocode/search?q=&country=in&limit=5
       ├─ Reverse geocode ──► GET /api/maps/geocode/reverse?lat=&lng=
       ├─ Browser GPS     ──► navigator.geolocation (one-time, user-initiated only)
       └─ Confirm pin     ──► POST /api/orders (deliveryLatitude, deliveryLongitude, address)
                                  └─ OrderService (finite check + 6-decimal rounding)
                                      └─ PostgreSQL orders table
```

Why geocoding is proxied through Spring Boot:
- Commercial API keys (`GEOCODING_API_KEY`) stay strictly on the server.
- Enforces JWT authentication and validates query/coordinate bounds.
- Sends proper `User-Agent` headers and isolates vendor-specific parsing behind `GeocodingProvider`.
- Allows swapping OpenStreetMap Nominatim for a commercial provider (e.g., Google Maps, Mapbox, HERE, LocationIQ, or self-hosted Nominatim) with zero frontend changes.

---

## 2. Map & Geocoding Provider Details

- **Frontend tiles:** `leaflet` + `react-leaflet` (`v4`, React 18 compatible). Configurable via `VITE_MAP_TILE_URL` and `VITE_MAP_TILE_ATTRIBUTION` (defaults to OpenStreetMap standard tiles for local development).
- **Backend geocoding interface:** [GeocodingProvider.java](file:///Users/apple/Documents/3@year/projects/Tomato_project/src/main/java/com/tomatolive/modules/maps/service/GeocodingProvider.java).
- **Local dev adapter:** [NominatimGeocodingProvider.java](file:///Users/apple/Documents/3@year/projects/Tomato_project/src/main/java/com/tomatolive/modules/maps/service/NominatimGeocodingProvider.java) (4s connect/read timeout, India-scoped `countrycodes=in`, graceful `503 GEOCODING_UNAVAILABLE` on failure — never fabricates addresses).
- **Routing & road ETA:** Existing `RoutingProvider` / `OsrmRoutingProvider` computes road duration from rider location to the confirmed delivery coordinates (`ROUTING_PROVIDER_BASE_URL`).

---

## 3. Coordinate Format & Database Storage

- **API format:** Decimal degrees (`latitude` in `[-90, 90]`, `longitude` in `[-180, 180]`), rounded to `6` decimal places (~`0.11 m` precision) server-side in [OrderService.java](file:///Users/apple/Documents/3@year/projects/Tomato_project/src/main/java/com/tomatolive/modules/order/service/OrderService.java). Non-finite (`NaN`/`Infinity`) values are rejected with `400 VALIDATION_ERROR`.
- **Order mapping:** `latitude` → `delivery_latitude`, `longitude` → `delivery_longitude` (consistent across DTOs, entity, and SQL — never swapped).
- **PostgreSQL storage (local reality):** Because PostGIS is **not** installed in `/Library/PostgreSQL/17` on this host, existing `V4__create_order_payment_tables.sql` stores immutable drop-off coordinates as `DOUBLE PRECISION NOT NULL` with range `CHECK` constraints (`chk_orders_delivery_latitude`, `chk_orders_delivery_longitude`) and index `idx_orders_delivery_location (delivery_latitude, delivery_longitude)`. **No incompatible PostGIS columns or duplicate address tables were added.** When deploying on PostgreSQL with PostGIS in cloud/Docker, a future forward migration (`V12__*.sql`) can add a `geography(Point, 4326)` column if DB-side spatial joins on orders are required.
- **Dispatch & Redis GEO:** Rider pickup discovery (`DispatchService`) searches **Redis GEO** (`riders:geo`) near the restaurant's pickup coordinates while preserving online checks, capacity reservations, and PostgreSQL locking/partial unique indexes. Confirmed `order.deliveryLatitude`/`deliveryLongitude` drive customer tracking, ETA routing, and delivery confirmation.

---

## 4. API Changes

| Method | Path | Auth | Description |
| --- | --- | --- | --- |
| `GET` | `/api/maps/geocode/search?q=&country=in&limit=5` | JWT required | Forward address search (`q` length `3–200`, `limit` `1–8`). |
| `GET` | `/api/maps/geocode/reverse?lat=&lng=` | JWT required | Reverse geocode coordinates (`lat` in `[-90,90]`, `lng` in `[-180,180]`). |
| `POST` | `/api/orders` | JWT required | Existing contract preserved; adds finite check and 6-decimal rounding in `OrderService`. |

---

## 5. Environment Configuration

Backend ([.env.example](file:///Users/apple/Documents/3@year/projects/Tomato_project/.env.example)):
```env
GEOCODING_PROVIDER=nominatim
GEOCODING_BASE_URL=https://nominatim.openstreetmap.org
GEOCODING_API_KEY=
GEOCODING_USER_AGENT=TomatoLiveLocalDev/0.1
GEOCODING_TIMEOUT_MS=4000
GEOCODING_COUNTRY_CODE=in
```

Frontend ([frontend/.env.example](file:///Users/apple/Documents/3@year/projects/Tomato_project/frontend/.env.example)):
```env
VITE_MAP_TILE_URL=https://{s}.tile.openstreetmap.org/{z}/{x}/{y}.png
VITE_MAP_TILE_ATTRIBUTION=&copy; OpenStreetMap contributors
```

---

## 6. Security & Privacy

- `navigator.geolocation` is invoked **only** after the customer clicks **Use My Current Location**, with an explicit on-screen explanation.
- No continuous customer tracking; no customer GPS history table.
- Manual latitude/longitude inputs removed from the customer checkout form.
- No hardcoded or auto-confirmed customer coordinates; checkout stays disabled until the user confirms a pin and fills required address fields.
- Delivery coordinates are exposed only on authorized order/tracking endpoints.
- Container CSP in [frontend/nginx.conf](file:///Users/apple/Documents/3@year/projects/Tomato_project/frontend/nginx.conf) explicitly allows `https://*.tile.openstreetmap.org` in `img-src`.

---

## 7. Production Deployment Requirements

- **Do NOT use public `nominatim.openstreetmap.org` for high-volume production traffic** (strict 1 req/sec policy). Use a licensed commercial provider (Google Maps Platform, Mapbox, HERE, LocationIQ) or a self-hosted Nominatim/Photon cluster behind `GEOCODING_BASE_URL` + server-side `GEOCODING_API_KEY`.
- Use a commercial tile provider (or self-hosted vector tiles) in `VITE_MAP_TILE_URL` with appropriate SLA and attribution.
- Add rate limiting on `/api/maps/geocode/**` before public launch.
- Configure `ROUTING_PROVIDER_BASE_URL` (OSRM or commercial routing) so ETA calculations use real road durations rather than returning explicit `UNAVAILABLE`.

---

## 8. Verification Results

- **Backend (`GeocodingControllerWebTest`, `OrderServiceTest`, `OrderControllerWebTest`, `AuthSecurityWebTest`):** Verified auth enforcement (`401`), valid search/reverse responses, invalid latitude (`400`), and provider failure handling (`503 GEOCODING_UNAVAILABLE`).
- **Frontend (`npm --prefix frontend run test` & `npm --prefix frontend run build`):** Verified Vitest suite and production Vite bundle including Leaflet assets (`marker-icon.png`, CSS).
- **Manual browser checks to run after restarting Spring Boot:** Search an address in Vijayawada, select suggestion, click **Use My Current Location** (and test permission denial), drag pin, edit address fields, click **Confirm Delivery Location**, place an order, and confirm `delivery_latitude`/`delivery_longitude` in PostgreSQL `orders`.

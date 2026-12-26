# Tomato Live — Phase 8 Report: React Frontend & Backend Integration

**Date:** 2026-12-26  
**Frontend Stack:** React `18.3.1`, Vite `6.4.6`, React Router `6.30.0`, Axios `1.8.4`, Vitest `3.2.7`, Testing Library  
**Backend Integration Base:** `VITE_API_BASE_URL` (default `http://localhost:8080`)

---

## 1. Backend Read Endpoints Added for Real Frontend Data

- `src/main/java/com/tomatolive/modules/restaurant/api/RestaurantCatalogController.java`
  - `GET /api/restaurants` (public active restaurants from PostgreSQL)
  - `GET /api/restaurants/{id}` (restaurant details)
  - `GET /api/restaurants/{id}/menu` (available `menu_items` from PostgreSQL)
- `src/main/java/com/tomatolive/modules/auth/api/ProfileController.java`
  - `GET /api/me/profile` (authenticated — returns `userId`, `email`, `fullName`, `role`, `customerId`, `restaurantId`, `riderId`)
- Extended `SecurityConfig.java` (`permitAll` on public `GET /api/restaurants`, `/api/restaurants/*`, `/api/restaurants/*/menu` only; `/api/restaurants/*/orders` stays authenticated), `RestaurantRepository.java`, and `RiderRepository.java`.

---

## 2. Frontend Architecture (`frontend/`)

```text
frontend/
├── .env.example              # VITE_API_BASE_URL=http://localhost:8080
├── index.html
├── package.json
├── vite.config.js
└── src/
    ├── api/client.js         # Axios instance, JWT Bearer interceptor, 401 refresh rotation
    ├── components/           # Navbar, ProtectedRoute
    ├── context/              # AuthContext, CartContext
    ├── pages/
    │   ├── auth/             # LoginPage, RegisterPage
    │   ├── customer/         # RestaurantsPage, RestaurantDetailPage, CartPage, OrdersPage, OrderTrackingPage, NotificationsPage
    │   ├── restaurant/       # RestaurantDashboardPage
    │   ├── rider/            # RiderDashboardPage (real navigator.geolocation)
    │   └── admin/            # AdminDashboardPage (GET /api/evaluation/metrics)
    ├── services/             # authStorage.js, trackingStream.js (fetch-streaming SSE)
    ├── styles/global.css
    └── test/                 # setup.js, app.test.jsx
```

### Security Highlights
- **No JWT in URLs:** `subscribeOrderTracking` in `src/services/trackingStream.js` uses `fetch()` streaming with `Authorization: Bearer <token>` and `Last-Event-ID` on reconnect (exponential backoff + `AbortController` cleanup).
- **No OpenAI keys in frontend:** AI support chat strictly calls `POST /api/support/ask` on Spring Boot.
- **No fake production data:** All pages query real Spring Boot APIs and render clear empty/error/unavailable states when DB records or routing data are absent.
- **No fake GPS coordinates:** `RiderDashboardPage` uses `navigator.geolocation.watchPosition`, handles permission denial/unsupported devices, and stops watching when switching `OFFLINE`.

---

## 3. Verification Results (Actual Execution)

| Check | Command | Actual Result |
| --- | --- | --- |
| Backend compile & tests | `mvn -B -o test -Dtest=AuthSecurityWebTest,OrderControllerWebTest,OrderServiceTest` | **`Tests run: 15, Failures: 0, Errors: 0, Skipped: 0 — BUILD SUCCESS`** (`31.509 s`) |
| Frontend install | `npm --prefix frontend install --no-audit --no-fund` | **`added 184 packages in 26s`** |
| Frontend unit tests | `npm --prefix frontend run test` | **`Test Files 1 passed (1), Tests 3 passed (3)`** (`1.74s`) |
| Frontend production build | `npm --prefix frontend run build` | **`dist/assets/index-*.js` built in `1.38s`** |

---

## 4. Running Locally

```bash
# Start frontend dev server on http://127.0.0.1:5173
cd frontend
cp .env.example .env
npm run dev
```

*(Ensure Spring Boot API is running on `http://localhost:8080` and `CORS_ALLOWED_ORIGINS` includes `http://localhost:5173,http://127.0.0.1:5173`, which is already the default.)*

---

## 5. Remaining Limitations

- Live end-to-end browser click-through against populated restaurants/menus/orders requires starting API (`8080`), worker (`8081`), and FastAPI (`8000`) together with real data.
- `AdminDashboardPage` displays real invariant metrics from `GET /api/evaluation/metrics`; full admin CRUD screens can be added once backend admin CRUD endpoints exist.
- Additional Vitest coverage (rider GPS denial, AI chat error state, restaurant status updates, Axios 401 refresh interceptor) can be expanded in Phase 10 testing.

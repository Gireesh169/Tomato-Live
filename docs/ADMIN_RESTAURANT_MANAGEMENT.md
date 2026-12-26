# Admin Restaurant & Menu Management

**Date:** 2026-12-26  
**Database Changes:** None required — reuses existing `restaurants` (`V3__create_actor_tables.sql`) and `menu_items` (`V10__create_menu_items.sql`) tables. Hibernate remains locked to `ddl-auto: validate`.

---

## 1. API Endpoints

### Public Customer Catalog (Unauthenticated `GET`, `ACTIVE` restaurants only)

| Method | Path | Behavior |
| --- | --- | --- |
| `GET` | `/api/restaurants` | Lists `ACTIVE` restaurants ordered by name. Inactive restaurants never appear. |
| `GET` | `/api/restaurants/{id}` | Returns details for an `ACTIVE` restaurant; returns `404` if inactive or missing. |
| `GET` | `/api/restaurants/{id}/menu` | Lists `available = true` menu items for an `ACTIVE` restaurant; returns `404` if inactive. |

### Admin Restaurant Management (`ROLE_ADMIN` only)

Secured by both `SecurityConfig` (`/api/admin/**` → `hasRole("ADMIN")`) and `@PreAuthorize("hasRole('ADMIN')")` on [AdminRestaurantController.java](file:///Users/apple/Documents/3@year/projects/Tomato_project/src/main/java/com/tomatolive/modules/restaurant/api/AdminRestaurantController.java).

| Method | Path | Behavior |
| --- | --- | --- |
| `GET` | `/api/admin/restaurants?q=&status=` | Lists and searches all restaurants (including inactive) by name, city, slug, or email, optionally filtered by `RestaurantStatus`. |
| `GET` | `/api/admin/restaurants/{id}` | Returns full restaurant details including inactive records. |
| `POST` | `/api/admin/restaurants` | Creates a restaurant (`201 Created`). Auto-generates a unique slug if omitted; defaults `ownerUserId` to the calling admin if omitted. |
| `PUT` | `/api/admin/restaurants/{id}` | Updates restaurant metadata, location, prep time, status, and `acceptingOrders`. |
| `PATCH` | `/api/admin/restaurants/{id}/status` | Transitions `status` (`PENDING_APPROVAL`, `ACTIVE`, `PAUSED`, `SUSPENDED`, `CLOSED`) and `acceptingOrders`. |

### Menu Management (`ROLE_ADMIN` or owning `ROLE_RESTAURANT` only)

Secured by `@PreAuthorize("hasAnyRole('ADMIN', 'RESTAURANT')")` on [MenuManagementController.java](file:///Users/apple/Documents/3@year/projects/Tomato_project/src/main/java/com/tomatolive/modules/restaurant/api/MenuManagementController.java) and `AuthorizationGuards.assertRestaurantOwnerAccess(...)` in [RestaurantManagementService.java](file:///Users/apple/Documents/3@year/projects/Tomato_project/src/main/java/com/tomatolive/modules/restaurant/service/RestaurantManagementService.java).

| Method | Path | Behavior |
| --- | --- | --- |
| `GET` | `/api/restaurants/{restaurantId}/menu/manage` | Lists all menu items (available and unavailable) for management. |
| `POST` | `/api/restaurants/{restaurantId}/menu` | Adds a menu item (`201 Created`). Price validated `>= 0` with 2-decimal precision; currency 3-letter uppercase ISO code (default `INR`). |
| `PUT` | `/api/restaurants/{restaurantId}/menu/{itemId}` | Edits a menu item belonging to the restaurant. |
| `PATCH` | `/api/restaurants/{restaurantId}/menu/{itemId}/availability` | Toggles `available` (`true`/`false`). |
| `DELETE` | `/api/restaurants/{restaurantId}/menu/{itemId}` | Deletes a menu item (`204 No Content`). |

---

## 2. Audit Logging

All mutations emit append-only records in `audit_logs` via `AuditLogService`:
- `RESTAURANT_CREATED`, `RESTAURANT_UPDATED`, `RESTAURANT_STATUS_CHANGED`
- `MENU_ITEM_CREATED`, `MENU_ITEM_UPDATED`, `MENU_ITEM_AVAILABILITY_CHANGED`, `MENU_ITEM_DELETED`

---

## 3. Frontend Components

- [AdminDashboardPage.jsx](file:///Users/apple/Documents/3@year/projects/Tomato_project/frontend/src/pages/admin/AdminDashboardPage.jsx) — Two tabs: **Restaurants & Menus** (search, status filter, add/edit restaurant form, activate/deactivate toggle, inline `MenuManager`) and **Platform Metrics** (`GET /api/evaluation/metrics`).
- [MenuManager.jsx](file:///Users/apple/Documents/3@year/projects/Tomato_project/frontend/src/components/MenuManager.jsx) — Reusable menu CRUD component (add, edit, toggle availability, delete) shared between `/admin` and `/restaurant`.
- [RestaurantDashboardPage.jsx](file:///Users/apple/Documents/3@year/projects/Tomato_project/frontend/src/pages/restaurant/RestaurantDashboardPage.jsx) — Adds an **Orders / Menu** toggle so restaurant owners manage their own menu directly.
- Customer browsing (`RestaurantsPage.jsx`, `RestaurantDetailPage.jsx`, `CartContext.jsx`) continues to read active restaurants and available menu items from `/api/restaurants` and `/api/restaurants/{id}/menu`.

---

## 4. Security & Validation Rules

- Public registration continues to assign `CUSTOMER` only.
- Customers and unauthenticated callers receive `403` / `401` on all `/api/admin/restaurants/**` and menu management endpoints.
- A `RESTAURANT` user cannot view `/manage`, add, edit, toggle, or delete items belonging to another owner's restaurant (`403 ACCESS_DENIED`).
- Latitude (`[-90, 90]`), longitude (`[-180, 180]`), `countryCode` (`^[A-Z]{2}$`), `prepTimeMinutes` (`[1, 240]`), `price` (`>= 0`, max 2 decimals), and `currency` (`^[A-Z]{3}$`) match PostgreSQL `CHECK` constraints.

---

## 5. Automated Tests

[RestaurantManagementWebTest.java](file:///Users/apple/Documents/3@year/projects/Tomato_project/src/test/java/com/tomatolive/modules/restaurant/api/RestaurantManagementWebTest.java) verifies:
1. Admin creates a restaurant (`PAUSED`).
2. Inactive restaurant is hidden from `GET /api/restaurants` and returns `404` on `GET /api/restaurants/{id}`.
3. Admin activates the restaurant (`ACTIVE`) and it appears publicly.
4. Owning restaurant owner and admin can add menu items; non-owning restaurant owner receives `403`.
5. Customer sees only `available = true` items on `GET /api/restaurants/{id}/menu`.
6. Owner deletes a menu item (`204`).
7. Unauthenticated caller gets `401`; `CUSTOMER` gets `403` on restaurant creation and menu mutation.

---

## 6. Remaining Work

- Dedicated UI flow to assign/link an existing `RESTAURANT`-role user account when creating a restaurant in `/admin` (currently the API accepts optional `ownerUserId`, defaulting to the creating admin user).
- Restaurant operating-hours CRUD (`restaurant_operating_hours` table) if needed later.
- Hard delete vs archive policy for restaurants (currently deactivated via `PAUSED`/`SUSPENDED`/`CLOSED` to preserve historical order integrity).

# Ride-hailing backend

API and real-time server for the rider app, driver app and admin panel.
Set up for Botswana (pula, +267 mobile numbers, Gaborone time); launch city Gaborone.

**Stack:** Node.js 22 + TypeScript, Fastify, Socket.IO, PostgreSQL 16 + PostGIS, Redis.

## What it does

| Area | Features |
|---|---|
| Sign-in | Phone number + SMS code, access/refresh tokens with rotation and theft detection |
| Riders | Fare estimates per vehicle class, request ride, live driver tracking, cancel, rate, history |
| Drivers | Apply with vehicle details, admin approval, go online/offline, receive offers, accept/decline, arrive → start → complete, drop a ride, report rider no-show, earnings |
| Dispatch | Nearest suitable driver first, one offer at a time, 15 s to respond, automatic hand-over to the next driver, search timeout |
| Admin | Approve/reject/suspend drivers, block users, edit prices and surge, ride audit trail, online-driver map data, stats |
| Payments | Cash, with platform commission tracked per ride. Card and mobile money can plug in later. |

## Run locally

```bash
docker compose up -d postgres redis   # or use your own Postgres+PostGIS and Redis
cp .env.example .env
npm install
npm run migrate
npm run create-admin -- 71234567 "Your Name"
npm run dev                            # http://localhost:3000/health
```

With `SMS_PROVIDER=console`, SMS codes are printed in the server log instead of being sent.

Tests need Postgres with an empty `ride_test` database, and Redis:

```bash
npm test
```

To run everything in Docker: `docker compose up --build`. The API container runs migrations on start.

## How a ride works

```
Rider app              Server                                    Driver app
---------              ------                                    ----------
POST /rides/estimate → route + price per class
POST /rides          → ride 'searching'
                       dispatcher (every 1 s): closest online,
                       approved, free driver of that class   →  socket 'ride:offer' (15 s)
                                                              ←  POST /rides/:id/accept
socket 'ride:updated' ← 'driver_assigned' (driver, car, phone)
socket 'driver:location' ← forwarded                          ←  socket 'driver:location' every 3-5 s
                                                              ←  POST /rides/:id/arrived | start | complete
socket 'ride:updated' ← each status change
POST /rides/:id/rate                                          ←  POST /rides/:id/rate
```

If the driver declines or ignores the offer, the next closest driver gets it. If nobody accepts
within `SEARCH_TIMEOUT_SECONDS` (3 min), the ride becomes `no_drivers`. If a driver drops an
accepted ride, it goes back to `searching` and that driver is not offered it again.

The price is fixed when the rider requests the ride (upfront pricing), and it is always calculated
on the server.

## API

All endpoints are under `/v1`. Send `Authorization: Bearer <accessToken>` except for the auth endpoints.
Errors look like `{"error": {"code": "RIDE_ALREADY_ACTIVE", "message": "..."}}`.
Money is in thebe (minor units): `4300` = P43.00.

**Auth:** `POST /auth/otp/request {phone}` · `POST /auth/otp/verify {phone, code}` · `POST /auth/refresh {refreshToken}` · `POST /auth/logout {refreshToken}` · `GET /me` · `PATCH /me {name}`

**Rider:** `GET /vehicle-classes` · `POST /rides/estimate {pickup, dropoff}` · `POST /rides {pickup, dropoff, vehicleClass, paymentMethod}` · `GET /rides/active` · `GET /rides?as=rider|driver&limit&before` · `GET /rides/:id` · `POST /rides/:id/cancel {reason?}` · `POST /rides/:id/rate {stars, comment?}`

**Driver:** `POST /drivers/apply {...vehicle}` · `GET /drivers/me` · `POST /drivers/me/online` · `POST /drivers/me/offline` · `POST /drivers/me/location {lat, lng, heading?, speed?}` · `GET /drivers/me/offer` · `GET /drivers/me/earnings?from&to` · `POST /rides/:id/accept|decline|arrived|start|complete` · `POST /rides/:id/cancel {reason?, riderNoShow?}`

**Admin:** `GET /admin/drivers?status&search` · `POST /admin/drivers/:id/approve|reject|suspend {reason?}` · `GET /admin/drivers/online` · `POST /admin/users/:id/block|unblock` · `GET /admin/rides?status` · `GET /admin/rides/:id` · `GET /admin/fare-configs` · `PUT /admin/fare-configs/:class` · `GET /admin/stats?from&to`

**Socket.IO:** connect with `auth: { token: accessToken }`.

| Event | Direction | Payload |
|---|---|---|
| `driver:location` | driver → server (with ack) | `{lat, lng, heading?, speed?}` |
| `ride:offer` | server → driver | ride details, fare, `distanceToPickupM`, `expiresAt` |
| `ride:offer_revoked` | server → driver | `{rideId, reason: expired \| cancelled \| driver_cancelled}` |
| `ride:updated` | server → rider and driver | full ride |
| `driver:location` | server → rider | `{rideId, lat, lng, heading, updatedAt}` |

On reconnect, apps should call `GET /rides/active` (and drivers `GET /drivers/me/offer`) to catch up on anything missed.

## Configuration

See `.env.example`. Settings to decide before launch:

- `DEFAULT_COUNTRY=BW`, `CURRENCY=BWP`, `TZ=Africa/Gaborone` are set. Sign-in accepts Botswana
  mobile numbers in local format (`71 234 567`) and foreign mobiles in international format.
- `SMS_PROVIDER`: `twilio` or `africastalking`, plus credentials.
- `ROUTING_PROVIDER`: `google` (needs `GOOGLE_MAPS_API_KEY`) or `osrm` (self-hosted). The default
  `haversine` uses straight-line distance × 1.35 and is only for development.
- `COMMISSION_PERCENT`: the platform's share.
- Prices: the Gaborone prices (migration `002`) are placeholders: Economy P10 base + P5/km + P0.50/min,
  minimum P25. Set real ones with `PUT /v1/admin/fare-configs/:class`.

## Not built yet

- Card and mobile money payments (in Botswana: Orange Money, Mascom MyZaka, BTC Smega), and collecting commission from drivers paid in cash
- Driver document uploads (licence and vehicle photos) and background checks
- Push notifications (FCM) for when the app is in the background
- Scheduled rides, promo codes, cancellation fees, automatic surge pricing
- SOS button and trip sharing
- Admin web panel UI (the API for it is done)

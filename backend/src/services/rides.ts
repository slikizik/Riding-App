import type pg from 'pg';
import { config } from '../config.js';
import { query, queryOne, tx, type Db } from '../db.js';
import { badRequest, conflict, notFound } from '../lib/errors.js';
import { haversineMeters } from '../lib/geo.js';
import type { LatLng } from '../lib/validate.js';
import * as locations from './locations.js';
import { notifyDriverRiderCancelled, notifyOfferRevoked, notifyRider, type RiderEvent } from './notifications.js';
import { emitToUser, Events } from './notify.js';
import { calculateFare, commissionFor, getFareConfig, listActiveFareConfigs } from './pricing.js';
import { getRoute } from './routing.js';

export type RideStatus =
  | 'searching'
  | 'driver_assigned'
  | 'driver_arrived'
  | 'in_progress'
  | 'completed'
  | 'cancelled'
  | 'no_drivers';

export const ACTIVE_STATUSES: RideStatus[] = ['searching', 'driver_assigned', 'driver_arrived', 'in_progress'];
const DRIVER_ACTIVE_STATUSES: RideStatus[] = ['driver_assigned', 'driver_arrived', 'in_progress'];
export const SUPPORTED_PAYMENT_METHODS = ['cash'] as const;
const MIN_TRIP_DISTANCE_M = 200;
/** How long a driver must wait at pickup before they can cancel as "rider no-show" */
export const NO_SHOW_WAIT_SECONDS = 5 * 60;

type Viewer = 'rider' | 'driver' | 'admin';

// ---------------------------------------------------------------------------
// Reading rides
// ---------------------------------------------------------------------------
const RIDE_SELECT = `
  SELECT r.id, r.rider_id, r.driver_id, r.status, r.vehicle_class,
    ST_Y(r.pickup::geometry) AS pickup_lat, ST_X(r.pickup::geometry) AS pickup_lng, r.pickup_address,
    ST_Y(r.dropoff::geometry) AS dropoff_lat, ST_X(r.dropoff::geometry) AS dropoff_lng, r.dropoff_address,
    r.distance_m, r.duration_s, r.fare, r.currency, r.surge_multiplier, r.payment_method,
    r.cancelled_by, r.cancel_reason, r.requested_at, r.assigned_at, r.arrived_at, r.started_at,
    r.completed_at, r.cancelled_at,
    ru.name AS rider_name, ru.phone AS rider_phone, ru.rating_avg AS rider_rating,
    du.name AS driver_name, du.phone AS driver_phone, d.rating_avg AS driver_rating,
    d.vehicle_make, d.vehicle_model, d.vehicle_color, d.vehicle_plate, d.vehicle_class AS driver_vehicle_class
  FROM rides r
  JOIN users ru ON ru.id = r.rider_id
  LEFT JOIN drivers d ON d.user_id = r.driver_id
  LEFT JOIN users du ON du.id = r.driver_id`;

export interface RideRow {
  id: string;
  rider_id: string;
  driver_id: string | null;
  status: RideStatus;
  vehicle_class: string;
  pickup_lat: number;
  pickup_lng: number;
  pickup_address: string | null;
  dropoff_lat: number;
  dropoff_lng: number;
  dropoff_address: string | null;
  distance_m: number;
  duration_s: number;
  fare: number;
  currency: string;
  surge_multiplier: number;
  payment_method: string;
  cancelled_by: string | null;
  cancel_reason: string | null;
  requested_at: Date;
  assigned_at: Date | null;
  arrived_at: Date | null;
  started_at: Date | null;
  completed_at: Date | null;
  cancelled_at: Date | null;
  rider_name: string | null;
  rider_phone: string;
  rider_rating: number | null;
  driver_name: string | null;
  driver_phone: string | null;
  driver_rating: number | null;
  vehicle_make: string | null;
  vehicle_model: string | null;
  vehicle_color: string | null;
  vehicle_plate: string | null;
  driver_vehicle_class: string | null;
}

export function loadRide(id: string, db?: Db) {
  return queryOne<RideRow>(`${RIDE_SELECT} WHERE r.id = $1`, [id], db);
}

/** Shapes a ride for the API. Phone numbers are only shared while the ride is in progress. */
export function toRideDto(r: RideRow, viewer: Viewer) {
  const contactVisible = viewer === 'admin' || DRIVER_ACTIVE_STATUSES.includes(r.status);
  return {
    id: r.id,
    status: r.status,
    vehicleClass: r.vehicle_class,
    pickup: { lat: r.pickup_lat, lng: r.pickup_lng, address: r.pickup_address },
    dropoff: { lat: r.dropoff_lat, lng: r.dropoff_lng, address: r.dropoff_address },
    distanceM: r.distance_m,
    durationS: r.duration_s,
    fare: r.fare,
    currency: r.currency,
    surgeMultiplier: r.surge_multiplier,
    paymentMethod: r.payment_method,
    requestedAt: r.requested_at,
    assignedAt: r.assigned_at,
    arrivedAt: r.arrived_at,
    startedAt: r.started_at,
    completedAt: r.completed_at,
    cancelledAt: r.cancelled_at,
    cancelledBy: r.cancelled_by,
    cancelReason: r.cancel_reason,
    rider:
      viewer === 'rider'
        ? undefined
        : {
            id: r.rider_id,
            name: r.rider_name,
            rating: r.rider_rating,
            phone: contactVisible ? r.rider_phone : undefined,
          },
    driver:
      viewer === 'driver' || !r.driver_id
        ? viewer === 'driver' ? undefined : null
        : {
            id: r.driver_id,
            name: r.driver_name,
            rating: r.driver_rating,
            phone: contactVisible ? r.driver_phone : undefined,
            vehicle: {
              make: r.vehicle_make,
              model: r.vehicle_model,
              color: r.vehicle_color,
              plate: r.vehicle_plate,
              class: r.driver_vehicle_class,
            },
          },
  };
}

export type RideDto = ReturnType<typeof toRideDto> & {
  driverLocation?: { lat: number; lng: number; heading?: number; updatedAt: number } | null;
};

/** Ride DTO plus the driver's live position for the rider while the driver is on the way / on trip */
async function withDriverLocation(r: RideRow, viewer: Viewer): Promise<RideDto> {
  const dto: RideDto = toRideDto(r, viewer);
  if (viewer !== 'driver' && r.driver_id && DRIVER_ACTIVE_STATUSES.includes(r.status)) {
    const loc = await locations.getLocation(r.driver_id);
    dto.driverLocation = loc ? { lat: loc.lat, lng: loc.lng, heading: loc.heading, updatedAt: loc.ts } : null;
  }
  return dto;
}

export function viewerOf(r: { rider_id: string; driver_id: string | null }, userId: string, isAdmin: boolean): Viewer {
  if (r.rider_id === userId) return 'rider';
  if (r.driver_id === userId) return 'driver';
  if (isAdmin) return 'admin';
  throw notFound('Ride');
}

export async function getRide(id: string, userId: string, isAdmin = false) {
  const r = await loadRide(id);
  if (!r) throw notFound('Ride');
  return withDriverLocation(r, viewerOf(r, userId, isAdmin));
}

export async function getActiveRide(userId: string) {
  const r = await queryOne<RideRow>(
    `${RIDE_SELECT} WHERE (r.rider_id = $1 OR r.driver_id = $1) AND r.status = ANY($2::ride_status[])
     ORDER BY r.requested_at DESC LIMIT 1`,
    [userId, ACTIVE_STATUSES],
  );
  return r ? withDriverLocation(r, viewerOf(r, userId, false)) : null;
}

export async function listRides(userId: string, as: 'rider' | 'driver', limit: number, before?: Date) {
  const col = as === 'rider' ? 'r.rider_id' : 'r.driver_id';
  const rows = await query<RideRow>(
    `${RIDE_SELECT} WHERE ${col} = $1 AND ($2::timestamptz IS NULL OR r.requested_at < $2)
     ORDER BY r.requested_at DESC LIMIT $3`,
    [userId, before ?? null, limit],
  );
  return rows.map((r) => toRideDto(r, as));
}

/**
 * Notifies rider and driver that a ride changed (live connection), and sends a push
 * notification for the events that matter when the app is closed.
 */
export async function broadcastRide(rideId: string, push: { rider?: RiderEvent; riderCancelledDriver?: string | null } = {}) {
  const r = await loadRide(rideId);
  if (!r) return;
  if (push.rider) notifyRider(r, push.rider);
  if (push.riderCancelledDriver) notifyDriverRiderCancelled(push.riderCancelledDriver, rideId);
  emitToUser(r.rider_id, Events.RIDE_UPDATED, await withDriverLocation(r, 'rider'));
  if (r.driver_id) emitToUser(r.driver_id, Events.RIDE_UPDATED, toRideDto(r, 'driver'));
}

export async function logEvent(db: Db, rideId: string, type: string, actorId: string | null, data?: unknown) {
  await db.query('INSERT INTO ride_events (ride_id, type, actor_id, data) VALUES ($1, $2, $3, $4)', [
    rideId,
    type,
    actorId,
    data === undefined ? null : JSON.stringify(data),
  ]);
}

async function lockRide(c: pg.PoolClient, rideId: string) {
  const r = await queryOne<{ id: string; status: RideStatus; rider_id: string; driver_id: string | null; arrived_at: Date | null }>(
    'SELECT id, status, rider_id, driver_id, arrived_at FROM rides WHERE id = $1 FOR UPDATE',
    [rideId],
    c,
  );
  if (!r) throw notFound('Ride');
  return r;
}

/** Cancels any pending offer for a ride; returns the drivers who had it */
async function revokePendingOffers(c: pg.PoolClient, rideId: string) {
  const rows = await query<{ driver_id: string }>(
    `UPDATE ride_offers SET status = 'cancelled', responded_at = now()
     WHERE ride_id = $1 AND status = 'pending' RETURNING driver_id`,
    [rideId],
    c,
  );
  return rows.map((r) => r.driver_id);
}

// ---------------------------------------------------------------------------
// Rider actions
// ---------------------------------------------------------------------------
/**
 * Minutes until the nearest free driver of each ride type could reach the pickup (rough:
 * straight line adjusted for roads, at city speed). Missing type = no free car nearby.
 */
export async function carEtas(pickup: LatLng): Promise<Map<string, number>> {
  const nearby = await locations.findNearbyDrivers(pickup.lat, pickup.lng, config.DISPATCH_RADIUS_M, 50);
  if (!nearby.length) return new Map();
  const free = await query<{ user_id: string; vehicle_class: string }>(
    `SELECT d.user_id, d.vehicle_class FROM drivers d JOIN users u ON u.id = d.user_id
     WHERE d.user_id = ANY($1) AND d.status = 'approved' AND NOT u.is_blocked
       AND NOT EXISTS (SELECT 1 FROM rides r WHERE r.driver_id = d.user_id
                       AND r.status IN ('driver_assigned', 'driver_arrived', 'in_progress'))`,
    [nearby.map((n) => n.driverId)],
  );
  const classOf = new Map(free.map((f) => [f.user_id, f.vehicle_class]));
  const etas = new Map<string, number>();
  for (const n of nearby) {
    const cls = classOf.get(n.driverId);
    if (!cls || etas.has(cls)) continue; // nearby is sorted nearest first
    etas.set(cls, Math.max(1, Math.ceil((n.distanceM * 1.35) / (25_000 / 60))));
  }
  return etas;
}

export async function estimate(pickup: LatLng, dropoff: LatLng) {
  const [route, configs, etas] = await Promise.all([getRoute(pickup, dropoff), listActiveFareConfigs(), carEtas(pickup)]);
  return {
    distanceM: route.distanceM,
    durationS: route.durationS,
    currency: config.CURRENCY,
    options: configs.map((c) => ({
      vehicleClass: c.vehicle_class,
      displayName: c.display_name,
      seats: c.seats,
      fare: calculateFare(c, route.distanceM, route.durationS),
      surgeMultiplier: c.surge_multiplier,
      /** Minutes until the nearest free car of this type could be there; null = none nearby */
      etaMinutes: etas.get(c.vehicle_class) ?? null,
    })),
  };
}

export interface CreateRideInput {
  pickup: LatLng & { address?: string };
  dropoff: LatLng & { address?: string };
  vehicleClass: string;
  paymentMethod: string;
}

export async function createRide(riderId: string, input: CreateRideInput) {
  if (!(SUPPORTED_PAYMENT_METHODS as readonly string[]).includes(input.paymentMethod)) {
    throw badRequest('PAYMENT_METHOD_UNAVAILABLE', `Payment method '${input.paymentMethod}' is not available yet`);
  }
  if (haversineMeters(input.pickup, input.dropoff) < MIN_TRIP_DISTANCE_M) {
    throw badRequest('TRIP_TOO_SHORT', 'Pickup and drop-off are too close together');
  }
  const fareCfg = await getFareConfig(input.vehicleClass);
  if (!fareCfg || !fareCfg.is_active) throw badRequest('INVALID_VEHICLE_CLASS', 'This vehicle class is not available');

  // Price is always computed on the server; the app only displays it
  const route = await getRoute(input.pickup, input.dropoff);
  const fare = calculateFare(fareCfg, route.distanceM, route.durationS);

  const rideId = await tx(async (c) => {
    let row: { id: string } | undefined;
    try {
      row = await queryOne<{ id: string }>(
        `INSERT INTO rides (rider_id, vehicle_class, pickup, pickup_address, dropoff, dropoff_address,
           distance_m, duration_s, fare, currency, surge_multiplier, payment_method)
         VALUES ($1, $2, ST_SetSRID(ST_MakePoint($3, $4), 4326)::geography, $5,
           ST_SetSRID(ST_MakePoint($6, $7), 4326)::geography, $8, $9, $10, $11, $12, $13, $14)
         RETURNING id`,
        [
          riderId, input.vehicleClass,
          input.pickup.lng, input.pickup.lat, input.pickup.address ?? null,
          input.dropoff.lng, input.dropoff.lat, input.dropoff.address ?? null,
          route.distanceM, route.durationS, fare, config.CURRENCY, fareCfg.surge_multiplier, input.paymentMethod,
        ],
        c,
      );
    } catch (err) {
      if ((err as { constraint?: string }).constraint === 'rides_one_active_per_rider') {
        throw conflict('RIDE_ALREADY_ACTIVE', 'You already have a ride in progress');
      }
      throw err;
    }
    await logEvent(c, row!.id, 'requested', riderId, { fare, route: route.provider });
    return row!.id;
  });
  return (await getRide(rideId, riderId))!;
}

export async function cancelByRider(rideId: string, riderId: string, reason?: string) {
  const { driverId, revokedDrivers } = await tx(async (c) => {
    const r = await lockRide(c, rideId);
    if (r.rider_id !== riderId) throw notFound('Ride');
    if (!['searching', 'driver_assigned', 'driver_arrived'].includes(r.status)) {
      throw conflict('INVALID_STATE', `Ride cannot be cancelled while ${r.status}`);
    }
    await c.query(
      `UPDATE rides SET status = 'cancelled', cancelled_by = 'rider', cancel_reason = $2,
         cancelled_at = now(), updated_at = now() WHERE id = $1`,
      [rideId, reason ?? null],
    );
    const revokedDrivers = await revokePendingOffers(c, rideId);
    await logEvent(c, rideId, 'cancelled_by_rider', riderId, { reason, previousStatus: r.status });
    return { driverId: r.driver_id, revokedDrivers };
  });
  for (const d of revokedDrivers) {
    emitToUser(d, Events.RIDE_OFFER_REVOKED, { rideId, reason: 'cancelled' });
    notifyOfferRevoked(d, rideId);
  }
  if (driverId) await locations.clearActiveRide(driverId);
  await broadcastRide(rideId, { riderCancelledDriver: driverId });
  return getRide(rideId, riderId);
}

export async function rate(rideId: string, userId: string, stars: number, comment?: string) {
  const r = await loadRide(rideId);
  if (!r) throw notFound('Ride');
  const viewer = viewerOf(r, userId, false);
  if (r.status !== 'completed') throw conflict('INVALID_STATE', 'Only completed rides can be rated');
  const rateeId = viewer === 'rider' ? r.driver_id! : r.rider_id;
  await tx(async (c) => {
    try {
      await c.query('INSERT INTO ratings (ride_id, rater_id, ratee_id, stars, comment) VALUES ($1, $2, $3, $4, $5)', [
        rideId, userId, rateeId, stars, comment ?? null,
      ]);
    } catch (err) {
      if ((err as { code?: string }).code === '23505') throw conflict('ALREADY_RATED', 'You already rated this ride');
      throw err;
    }
    // Driver ratings are only from riders (and vice versa), so separate the two roles
    const raterRole = viewer === 'rider' ? 'rider_id' : 'driver_id';
    const agg = `SELECT round(avg(rt.stars), 2) AS avg, count(*) AS cnt FROM ratings rt
                 JOIN rides rd ON rd.id = rt.ride_id WHERE rt.ratee_id = $1 AND rt.rater_id = rd.${raterRole}`;
    const table = viewer === 'rider' ? 'drivers' : 'users';
    const key = viewer === 'rider' ? 'user_id' : 'id';
    await c.query(
      `UPDATE ${table} SET (rating_avg, rating_count) = (SELECT avg, cnt FROM (${agg}) a), updated_at = now() WHERE ${key} = $1`,
      [rateeId],
    );
  });
  return { ok: true };
}

// ---------------------------------------------------------------------------
// Driver actions
// ---------------------------------------------------------------------------
export async function accept(rideId: string, driverId: string) {
  const riderId = await tx(async (c) => {
    const r = await lockRide(c, rideId);
    const offer = await queryOne<{ id: string }>(
      `SELECT id FROM ride_offers WHERE ride_id = $1 AND driver_id = $2 AND status = 'pending'
         AND expires_at > now() - interval '2 seconds' FOR UPDATE`,
      [rideId, driverId],
      c,
    );
    if (!offer || r.status !== 'searching') throw conflict('OFFER_UNAVAILABLE', 'This ride is no longer available');
    try {
      await c.query(
        `UPDATE rides SET status = 'driver_assigned', driver_id = $2, assigned_at = now(), updated_at = now() WHERE id = $1`,
        [rideId, driverId],
      );
    } catch (err) {
      if ((err as { constraint?: string }).constraint === 'rides_one_active_per_driver') {
        throw conflict('DRIVER_BUSY', 'You already have an active ride');
      }
      throw err;
    }
    await c.query(`UPDATE ride_offers SET status = 'accepted', responded_at = now() WHERE id = $1`, [offer.id]);
    await logEvent(c, rideId, 'driver_assigned', driverId);
    return r.rider_id;
  });
  await locations.setActiveRide(driverId, rideId, riderId);
  await broadcastRide(rideId, { rider: 'driver_assigned' });
  return getRide(rideId, driverId);
}

export async function decline(rideId: string, driverId: string) {
  await tx(async (c) => {
    await lockRide(c, rideId);
    const res = await c.query(
      `UPDATE ride_offers SET status = 'declined', responded_at = now()
       WHERE ride_id = $1 AND driver_id = $2 AND status = 'pending'`,
      [rideId, driverId],
    );
    if (res.rowCount === 0) throw conflict('OFFER_UNAVAILABLE', 'No pending offer for this ride');
    await logEvent(c, rideId, 'offer_declined', driverId);
  });
  return { ok: true };
}

const TRANSITIONS = {
  arrived: { from: 'driver_assigned', to: 'driver_arrived', column: 'arrived_at' },
  start: { from: 'driver_arrived', to: 'in_progress', column: 'started_at' },
  complete: { from: 'in_progress', to: 'completed', column: 'completed_at' },
} as const;

export async function advance(rideId: string, driverId: string, action: keyof typeof TRANSITIONS) {
  const t = TRANSITIONS[action];
  await tx(async (c) => {
    const r = await lockRide(c, rideId);
    if (r.driver_id !== driverId) throw notFound('Ride');
    if (r.status !== t.from) throw conflict('INVALID_STATE', `Cannot ${action} while ride is ${r.status}`);
    const updated = (await queryOne<{ fare: number; currency: string; payment_method: string }>(
      `UPDATE rides SET status = $2, ${t.column} = now(), updated_at = now() WHERE id = $1
       RETURNING fare, currency, payment_method`,
      [rideId, t.to],
      c,
    ))!;
    if (action === 'complete') {
      // Cash is collected by the driver at drop-off; the platform's commission is owed by the driver
      await c.query(
        `INSERT INTO payments (ride_id, driver_id, method, amount, commission, currency, status)
         VALUES ($1, $2, $3, $4, $5, $6, $7)`,
        [
          rideId, driverId, updated.payment_method, updated.fare,
          commissionFor(updated.fare, config.COMMISSION_PERCENT), updated.currency,
          updated.payment_method === 'cash' ? 'paid' : 'pending',
        ],
      );
    }
    await logEvent(c, rideId, t.to, driverId);
  });
  if (action === 'complete') await locations.clearActiveRide(driverId);
  await broadcastRide(rideId, {
    rider: action === 'arrived' ? 'driver_arrived' : action === 'complete' ? 'completed' : undefined,
  });
  return getRide(rideId, driverId);
}

/**
 * Driver drops an accepted ride. Normally the ride goes back to searching so the rider gets
 * another driver. If the rider didn't show up after the wait time, the ride is cancelled instead.
 */
export async function cancelByDriver(rideId: string, driverId: string, opts: { reason?: string; riderNoShow?: boolean }) {
  const riderId = await tx(async (c) => {
    const r = await lockRide(c, rideId);
    if (r.driver_id !== driverId) throw notFound('Ride');
    if (r.status !== 'driver_assigned' && r.status !== 'driver_arrived') {
      throw conflict('INVALID_STATE', `Ride cannot be cancelled while ${r.status}`);
    }
    if (opts.riderNoShow) {
      if (r.status !== 'driver_arrived' || !r.arrived_at) {
        throw conflict('INVALID_STATE', 'Mark yourself as arrived before reporting a no-show');
      }
      const waited = (Date.now() - r.arrived_at.getTime()) / 1000;
      if (waited < NO_SHOW_WAIT_SECONDS) {
        throw conflict('NO_SHOW_TOO_EARLY', `Please wait ${Math.ceil((NO_SHOW_WAIT_SECONDS - waited) / 60)} more minute(s) for the rider`);
      }
      await c.query(
        `UPDATE rides SET status = 'cancelled', cancelled_by = 'driver', cancel_reason = 'rider_no_show',
           cancelled_at = now(), updated_at = now() WHERE id = $1`,
        [rideId],
      );
      await logEvent(c, rideId, 'cancelled_rider_no_show', driverId);
    } else {
      // Ride goes back into the queue; this driver won't be offered it again (ride_offers unique)
      await c.query(
        `UPDATE rides SET status = 'searching', driver_id = NULL, assigned_at = NULL, arrived_at = NULL,
           search_started_at = now(), updated_at = now() WHERE id = $1`,
        [rideId],
      );
      await logEvent(c, rideId, 'driver_dropped', driverId, { reason: opts.reason });
    }
    return r.rider_id;
  });
  await locations.clearActiveRide(driverId);
  emitToUser(driverId, Events.RIDE_OFFER_REVOKED, { rideId, reason: 'driver_cancelled' });
  await broadcastRide(rideId, { rider: opts.riderNoShow ? 'rider_no_show' : 'driver_dropped' });
  return getRide(rideId, riderId);
}

export async function getPendingOffer(driverId: string) {
  const offer = await queryOne<{ ride_id: string; expires_at: Date; distance_to_pickup_m: number }>(
    `SELECT ride_id, expires_at, distance_to_pickup_m FROM ride_offers
     WHERE driver_id = $1 AND status = 'pending' AND expires_at > now()`,
    [driverId],
  );
  if (!offer) return null;
  const r = await loadRide(offer.ride_id);
  return r ? buildOffer(r, offer.distance_to_pickup_m, offer.expires_at) : null;
}

/** What a driver sees when a ride is offered to them */
export function buildOffer(r: RideRow, distanceToPickupM: number, expiresAt: Date) {
  return {
    rideId: r.id,
    expiresAt,
    // Phones' clocks can be off, so also say how long is left
    expiresInSeconds: Math.max(0, Math.round((expiresAt.getTime() - Date.now()) / 1000)),
    distanceToPickupM,
    pickup: { lat: r.pickup_lat, lng: r.pickup_lng, address: r.pickup_address },
    dropoff: { lat: r.dropoff_lat, lng: r.dropoff_lng, address: r.dropoff_address },
    distanceM: r.distance_m,
    durationS: r.duration_s,
    fare: r.fare,
    currency: r.currency,
    // What the driver keeps: riders pay cash to the driver, who owes the platform its commission
    commission: commissionFor(r.fare, config.COMMISSION_PERCENT),
    driverEarnings: r.fare - commissionFor(r.fare, config.COMMISSION_PERCENT),
    paymentMethod: r.payment_method,
    vehicleClass: r.vehicle_class,
    rider: { name: r.rider_name, rating: r.rider_rating },
  };
}

/** One cancel endpoint for both sides: the caller's role on the ride decides what happens */
export async function cancel(rideId: string, userId: string, opts: { reason?: string; riderNoShow?: boolean }) {
  const r = await queryOne<{ rider_id: string; driver_id: string | null }>(
    'SELECT rider_id, driver_id FROM rides WHERE id = $1',
    [rideId],
  );
  if (!r) throw notFound('Ride');
  const viewer = viewerOf(r, userId, false);
  return viewer === 'driver' ? cancelByDriver(rideId, userId, opts) : cancelByRider(rideId, userId, opts.reason);
}

import { config } from '../config.js';
import { pool, query, queryOne } from '../db.js';
import * as locations from './locations.js';
import { notifyOffer, notifyOfferRevoked } from './notifications.js';
import { emitToUser, Events } from './notify.js';
import { broadcastRide, buildOffer, loadRide, logEvent, type RideStatus } from './rides.js';

/**
 * Matches waiting rides to drivers. Runs every DISPATCH_TICK_MS:
 *   1. Pending offers past their deadline are expired.
 *   2. Rides searching for too long become 'no_drivers'.
 *   3. Every searching ride without a live offer is offered to the closest suitable driver.
 *
 * Offers go to one driver at a time. State lives in Postgres (not in memory), so a restart
 * loses nothing, and several API servers can run the dispatcher together: rows are claimed
 * with FOR UPDATE SKIP LOCKED.
 */

// Grace period so a driver who taps "accept" right at the deadline still gets the ride
const ACCEPT_GRACE = "interval '2 seconds'";

export async function dispatchTick() {
  await expireOffers();
  await timeoutSearches();
  await offerWaitingRides();
}

async function expireOffers() {
  const expired = await query<{ ride_id: string; driver_id: string }>(
    `UPDATE ride_offers SET status = 'expired', responded_at = now()
     WHERE status = 'pending' AND expires_at < now() - ${ACCEPT_GRACE}
     RETURNING ride_id, driver_id`,
  );
  for (const o of expired) {
    emitToUser(o.driver_id, Events.RIDE_OFFER_REVOKED, { rideId: o.ride_id, reason: 'expired' });
    notifyOfferRevoked(o.driver_id, o.ride_id);
  }
}

async function timeoutSearches() {
  const client = await pool.connect();
  let timedOut: string[] = [];
  let revoked: { ride_id: string; driver_id: string }[] = [];
  try {
    await client.query('BEGIN');
    timedOut = (
      await client.query<{ id: string }>(
        `UPDATE rides SET status = 'no_drivers', updated_at = now()
         WHERE id IN (
           SELECT id FROM rides WHERE status = 'searching'
             AND search_started_at < now() - make_interval(secs => $1)
           FOR UPDATE SKIP LOCKED)
         RETURNING id`,
        [config.SEARCH_TIMEOUT_SECONDS],
      )
    ).rows.map((r) => r.id);
    if (timedOut.length) {
      revoked = (
        await client.query<{ ride_id: string; driver_id: string }>(
          `UPDATE ride_offers SET status = 'cancelled', responded_at = now()
           WHERE ride_id = ANY($1) AND status = 'pending' RETURNING ride_id, driver_id`,
          [timedOut],
        )
      ).rows;
      for (const id of timedOut) await logEvent(client, id, 'no_drivers', null);
    }
    await client.query('COMMIT');
  } catch (err) {
    await client.query('ROLLBACK').catch(() => {});
    throw err;
  } finally {
    client.release();
  }
  for (const o of revoked) {
    emitToUser(o.driver_id, Events.RIDE_OFFER_REVOKED, { rideId: o.ride_id, reason: 'cancelled' });
    notifyOfferRevoked(o.driver_id, o.ride_id);
  }
  for (const id of timedOut) await broadcastRide(id, { rider: 'no_drivers' });
}

async function offerWaitingRides() {
  const waiting = await query<{ id: string }>(
    `SELECT r.id FROM rides r
     WHERE r.status = 'searching'
       AND NOT EXISTS (SELECT 1 FROM ride_offers o WHERE o.ride_id = r.id AND o.status = 'pending')
     ORDER BY r.search_started_at LIMIT 50`,
  );
  for (const { id } of waiting) {
    try {
      await offerRide(id);
    } catch (err) {
      console.error(`[dispatch] failed to offer ride ${id}:`, err);
    }
  }
}

async function offerRide(rideId: string) {
  const client = await pool.connect();
  let offer: { driverId: string; distanceM: number; expiresAt: Date } | null = null;
  try {
    await client.query('BEGIN');
    const ride = await queryOne<{ status: RideStatus; vehicle_class: string; lat: number; lng: number }>(
      `SELECT status, vehicle_class, ST_Y(pickup::geometry) AS lat, ST_X(pickup::geometry) AS lng
       FROM rides WHERE id = $1 FOR UPDATE SKIP LOCKED`,
      [rideId],
      client,
    );
    // Locked by another dispatcher, or changed since we looked
    if (!ride || ride.status !== 'searching') {
      await client.query('ROLLBACK');
      return;
    }

    const nearby = await locations.findNearbyDrivers(ride.lat, ride.lng, config.DISPATCH_RADIUS_M, 30);
    if (nearby.length) {
      // Keep only drivers who can take this ride right now
      const eligible = new Set(
        (
          await query<{ user_id: string }>(
            `SELECT d.user_id FROM drivers d
             JOIN users u ON u.id = d.user_id
             WHERE d.user_id = ANY($1) AND d.status = 'approved' AND NOT u.is_blocked
               AND d.vehicle_class = $2
               AND NOT EXISTS (SELECT 1 FROM rides r WHERE r.driver_id = d.user_id
                               AND r.status IN ('driver_assigned', 'driver_arrived', 'in_progress'))
               AND NOT EXISTS (SELECT 1 FROM ride_offers o WHERE o.driver_id = d.user_id AND o.status = 'pending')
               AND NOT EXISTS (SELECT 1 FROM ride_offers o WHERE o.driver_id = d.user_id AND o.ride_id = $3)`,
            [nearby.map((n) => n.driverId), ride.vehicle_class, rideId],
            client,
          )
        ).map((r) => r.user_id),
      );
      for (const candidate of nearby) {
        if (!eligible.has(candidate.driverId)) continue;
        await client.query('SAVEPOINT offer');
        try {
          const row = await queryOne<{ expires_at: Date }>(
            `INSERT INTO ride_offers (ride_id, driver_id, distance_to_pickup_m, expires_at)
             VALUES ($1, $2, $3, now() + make_interval(secs => $4)) RETURNING expires_at`,
            [rideId, candidate.driverId, candidate.distanceM, config.OFFER_TIMEOUT_SECONDS],
            client,
          );
          offer = { driverId: candidate.driverId, distanceM: candidate.distanceM, expiresAt: row!.expires_at };
          break;
        } catch (err) {
          // Driver got another offer in the meantime (unique index); try the next one
          if ((err as { code?: string }).code !== '23505') throw err;
          await client.query('ROLLBACK TO SAVEPOINT offer');
        }
      }
    }
    if (offer) {
      await client.query('UPDATE rides SET dispatch_attempts = dispatch_attempts + 1 WHERE id = $1', [rideId]);
      await logEvent(client, rideId, 'offered', null, { driverId: offer.driverId, distanceM: offer.distanceM });
    }
    await client.query('COMMIT');
  } catch (err) {
    await client.query('ROLLBACK').catch(() => {});
    throw err;
  } finally {
    client.release();
  }

  if (offer) {
    const r = await loadRide(rideId);
    if (r) {
      const payload = buildOffer(r, offer.distanceM, offer.expiresAt);
      emitToUser(offer.driverId, Events.RIDE_OFFER, payload);
      notifyOffer(offer.driverId, payload);
    }
  }
}

// ---------------------------------------------------------------------------
// Background loop
// ---------------------------------------------------------------------------
let timer: NodeJS.Timeout | null = null;
let running = false;
let ticks = 0;

export function startDispatcher() {
  if (timer) return;
  timer = setInterval(async () => {
    if (running) return; // previous tick still going
    running = true;
    try {
      await dispatchTick();
      if (++ticks % 30 === 0) await locations.pruneStaleDrivers();
    } catch (err) {
      console.error('[dispatch] tick failed:', err);
    } finally {
      running = false;
    }
  }, config.DISPATCH_TICK_MS);
}

export async function stopDispatcher() {
  if (timer) clearInterval(timer);
  timer = null;
  while (running) await new Promise((r) => setTimeout(r, 20));
}

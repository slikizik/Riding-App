import type { FastifyInstance } from 'fastify';
import { z } from 'zod';
import { query, queryOne } from '../db.js';
import { notFound } from '../lib/errors.js';
import { parse, uuidParam } from '../lib/validate.js';
import * as drivers from '../services/drivers.js';
import * as locations from '../services/locations.js';
import { loadRide, toRideDto, type RideRow } from '../services/rides.js';
import { authAdmin } from './guards.js';

export async function adminRoutes(app: FastifyInstance) {
  app.addHook('preHandler', async (req) => {
    await authAdmin(req);
  });

  // ---- Drivers ----
  app.get('/v1/admin/drivers', async (req) => {
    const q = parse(
      z.object({
        status: z.enum(['pending', 'approved', 'rejected', 'suspended']).optional(),
        search: z.string().optional(),
        limit: z.coerce.number().int().min(1).max(100).default(50),
        offset: z.coerce.number().int().min(0).default(0),
      }),
      req.query,
    );
    const rows = await query<drivers.DriverRow & { name: string | null; phone: string }>(
      `SELECT d.*, u.name, u.phone FROM drivers d JOIN users u ON u.id = d.user_id
       WHERE ($1::driver_status IS NULL OR d.status = $1)
         AND ($2::text IS NULL OR u.phone ILIKE '%' || $2 || '%' OR u.name ILIKE '%' || $2 || '%'
              OR d.vehicle_plate ILIKE '%' || $2 || '%')
       ORDER BY d.created_at DESC LIMIT $3 OFFSET $4`,
      [q.status ?? null, q.search ?? null, q.limit, q.offset],
    );
    return {
      items: await Promise.all(rows.map(async (r) => ({ ...(await drivers.toDriverDto(r)), name: r.name, phone: r.phone }))),
    };
  });

  for (const [action, status] of [
    ['approve', 'approved'],
    ['reject', 'rejected'],
    ['suspend', 'suspended'],
  ] as const) {
    app.post(`/v1/admin/drivers/:id/${action}`, async (req) => {
      const { id } = parse(uuidParam, req.params);
      const { reason } = parse(z.object({ reason: z.string().max(300).optional() }), req.body);
      return drivers.toDriverDto(await drivers.setStatus(id, status, reason));
    });
  }

  /** Online drivers and their positions, for a live map */
  app.get('/v1/admin/drivers/online', async () => {
    const ids = await locations.onlineDriverIds();
    const info = ids.length
      ? await query<{ user_id: string; name: string | null; phone: string; vehicle_plate: string; vehicle_class: string; vehicle_make: string; vehicle_model: string; vehicle_color: string }>(
          `SELECT d.user_id, u.name, u.phone, d.vehicle_plate, d.vehicle_class, d.vehicle_make, d.vehicle_model, d.vehicle_color
           FROM drivers d JOIN users u ON u.id = d.user_id WHERE d.user_id = ANY($1)`,
          [ids],
        )
      : [];
    const byId = new Map(info.map((i) => [i.user_id, i]));
    const items = await Promise.all(
      ids.map(async (id) => {
        const d = byId.get(id);
        return {
          driverId: id,
          name: d?.name ?? null,
          phone: d?.phone ?? null,
          vehicle: d ? `${d.vehicle_color} ${d.vehicle_make} ${d.vehicle_model}` : null,
          plate: d?.vehicle_plate ?? null,
          vehicleClass: d?.vehicle_class ?? null,
          location: await locations.getLocation(id),
          activeRide: await locations.getActiveRide(id),
        };
      }),
    );
    return { items };
  });

  // ---- Users ----
  app.get('/v1/admin/users', async (req) => {
    const q = parse(
      z.object({
        search: z.string().trim().optional(),
        limit: z.coerce.number().int().min(1).max(100).default(50),
        offset: z.coerce.number().int().min(0).default(0),
      }),
      req.query,
    );
    const items = await query(
      `SELECT u.id, u.phone, u.name, u.is_admin AS "isAdmin", u.is_blocked AS "isBlocked", u.rating_avg AS rating,
         u.rating_count AS "ratingCount", u.created_at AS "createdAt", d.status AS "driverStatus",
         (SELECT count(*) FROM rides r WHERE r.rider_id = u.id) AS "ridesAsRider",
         (SELECT count(*) FROM rides r WHERE r.driver_id = u.id AND r.status = 'completed') AS "tripsAsDriver"
       FROM users u LEFT JOIN drivers d ON d.user_id = u.id
       WHERE ($1::text IS NULL OR u.phone ILIKE '%' || $1 || '%' OR u.name ILIKE '%' || $1 || '%')
       ORDER BY u.created_at DESC LIMIT $2 OFFSET $3`,
      [q.search || null, q.limit, q.offset],
    );
    return { items };
  });

  for (const [action, blocked] of [
    ['block', true],
    ['unblock', false],
  ] as const) {
    app.post(`/v1/admin/users/:id/${action}`, async (req) => {
      const { id } = parse(uuidParam, req.params);
      const row = await queryOne('UPDATE users SET is_blocked = $2, updated_at = now() WHERE id = $1 RETURNING id', [id, blocked]);
      if (!row) throw notFound('User');
      if (blocked) {
        await drivers.goOffline(id);
        await query('UPDATE refresh_tokens SET revoked_at = now() WHERE user_id = $1 AND revoked_at IS NULL', [id]);
        await query('DELETE FROM push_tokens WHERE user_id = $1', [id]);
      }
      return { ok: true };
    });
  }

  // ---- Rides ----
  app.get('/v1/admin/rides', async (req) => {
    const q = parse(
      z.object({
        status: z
          .enum(['searching', 'driver_assigned', 'driver_arrived', 'in_progress', 'completed', 'cancelled', 'no_drivers'])
          .optional(),
        /** true: rides not finished yet (searching, on the way, waiting, on trip) */
        active: z.enum(['true', 'false']).optional(),
        limit: z.coerce.number().int().min(1).max(100).default(50),
        offset: z.coerce.number().int().min(0).default(0),
      }),
      req.query,
    );
    const ids = await query<{ id: string }>(
      `SELECT id FROM rides WHERE ($1::ride_status IS NULL OR status = $1)
         AND ($4::boolean IS NOT TRUE OR status IN ('searching', 'driver_assigned', 'driver_arrived', 'in_progress'))
       ORDER BY requested_at DESC LIMIT $2 OFFSET $3`,
      [q.status ?? null, q.limit, q.offset, q.active === 'true'],
    );
    const rows = (await Promise.all(ids.map((r) => loadRide(r.id)))).filter(Boolean) as RideRow[];
    return { items: rows.map((r) => toRideDto(r, 'admin')) };
  });

  app.get('/v1/admin/rides/:id', async (req) => {
    const { id } = parse(uuidParam, req.params);
    const r = await loadRide(id);
    if (!r) throw notFound('Ride');
    const [events, offers, payment] = await Promise.all([
      query('SELECT type, actor_id, data, created_at FROM ride_events WHERE ride_id = $1 ORDER BY id', [id]),
      query('SELECT driver_id, status, distance_to_pickup_m, offered_at, responded_at FROM ride_offers WHERE ride_id = $1 ORDER BY offered_at', [id]),
      queryOne('SELECT method, amount, commission, currency, status FROM payments WHERE ride_id = $1', [id]),
    ]);
    return { ride: toRideDto(r, 'admin'), events, offers, payment: payment ?? null };
  });

  // ---- Pricing ----
  app.get('/v1/admin/fare-configs', async () => query('SELECT * FROM fare_configs ORDER BY sort_order'));

  app.put('/v1/admin/fare-configs/:vehicleClass', async (req) => {
    const { vehicleClass } = parse(z.object({ vehicleClass: z.string().regex(/^[a-z0-9_]{2,30}$/) }), req.params);
    const money = z.number().int().min(0);
    const b = parse(
      z.object({
        displayName: z.string().min(1).max(40),
        seats: z.number().int().min(1).max(20).default(4),
        baseFare: money,
        perKm: money,
        perMinute: money,
        minimumFare: money,
        bookingFee: money.default(0),
        surgeMultiplier: z.number().min(1).max(5).default(1),
        sortOrder: z.number().int().default(0),
        isActive: z.boolean().default(true),
      }),
      req.body,
    );
    return queryOne(
      `INSERT INTO fare_configs (vehicle_class, display_name, seats, base_fare, per_km, per_minute, minimum_fare,
         booking_fee, surge_multiplier, sort_order, is_active)
       VALUES ($1, $2, $3, $4, $5, $6, $7, $8, $9, $10, $11)
       ON CONFLICT (vehicle_class) DO UPDATE SET display_name = EXCLUDED.display_name, seats = EXCLUDED.seats,
         base_fare = EXCLUDED.base_fare, per_km = EXCLUDED.per_km, per_minute = EXCLUDED.per_minute,
         minimum_fare = EXCLUDED.minimum_fare, booking_fee = EXCLUDED.booking_fee,
         surge_multiplier = EXCLUDED.surge_multiplier, sort_order = EXCLUDED.sort_order,
         is_active = EXCLUDED.is_active, updated_at = now()
       RETURNING *`,
      [vehicleClass, b.displayName, b.seats, b.baseFare, b.perKm, b.perMinute, b.minimumFare, b.bookingFee,
        b.surgeMultiplier, b.sortOrder, b.isActive],
    );
  });

  // ---- Dashboard ----
  app.get('/v1/admin/stats', async (req) => {
    const q = parse(z.object({ from: z.coerce.date().optional(), to: z.coerce.date().optional() }), req.query);
    const from = q.from ?? new Date(Date.now() - 24 * 3600 * 1000);
    const to = q.to ?? new Date();
    const rides = await query<{ status: string; count: number }>(
      'SELECT status, count(*) AS count FROM rides WHERE requested_at >= $1 AND requested_at < $2 GROUP BY status',
      [from, to],
    );
    const money = await queryOne<{ gross: number; commission: number }>(
      `SELECT coalesce(sum(amount), 0) AS gross, coalesce(sum(commission), 0) AS commission
       FROM payments WHERE status = 'paid' AND created_at >= $1 AND created_at < $2`,
      [from, to],
    );
    const pending = await queryOne<{ count: number }>(`SELECT count(*) AS count FROM drivers WHERE status = 'pending'`);
    return {
      from,
      to,
      ridesByStatus: Object.fromEntries(rides.map((r) => [r.status, r.count])),
      gross: money!.gross,
      commission: money!.commission,
      driversOnline: (await locations.onlineDriverIds()).length,
      driversPendingApproval: pending!.count,
    };
  });
}

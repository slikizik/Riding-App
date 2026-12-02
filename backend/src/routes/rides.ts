import type { FastifyInstance } from 'fastify';
import { z } from 'zod';
import { latLng, parse, place, uuidParam } from '../lib/validate.js';
import { listActiveFareConfigs } from '../services/pricing.js';
import { getRouteWithGeometry } from '../services/routing.js';
import * as rides from '../services/rides.js';
import { authDriver, authUser } from './guards.js';

export async function rideRoutes(app: FastifyInstance) {
  app.get('/v1/vehicle-classes', async () =>
    (await listActiveFareConfigs()).map((c) => ({ vehicleClass: c.vehicle_class, displayName: c.display_name, seats: c.seats })),
  );

  /** Road route between two points, for drawing on the map */
  app.get('/v1/route', async (req) => {
    await authUser(req);
    const point = z.string().regex(/^-?\d+(\.\d+)?,-?\d+(\.\d+)?$/).transform((s) => {
      const [lat, lng] = s.split(',').map(Number);
      return { lat, lng };
    }).pipe(latLng);
    const q = parse(z.object({ from: point, to: point }), req.query);
    const r = await getRouteWithGeometry(q.from, q.to);
    return { distanceM: r.distanceM, durationS: r.durationS, provider: r.provider, coordinates: r.coordinates ?? null };
  });

  // ---- Rider ----
  app.post('/v1/rides/estimate', async (req) => {
    await authUser(req);
    const body = parse(z.object({ pickup: latLng, dropoff: latLng }), req.body);
    return rides.estimate(body.pickup, body.dropoff);
  });

  app.post('/v1/rides', async (req, reply) => {
    const user = await authUser(req);
    const body = parse(
      z.object({
        pickup: place,
        dropoff: place,
        vehicleClass: z.string(),
        paymentMethod: z.string().default('cash'),
      }),
      req.body,
    );
    reply.code(201);
    return rides.createRide(user.id, body);
  });

  app.get('/v1/rides/active', async (req) => {
    const user = await authUser(req);
    return { ride: await rides.getActiveRide(user.id) };
  });

  app.get('/v1/rides', async (req) => {
    const user = await authUser(req);
    const q = parse(
      z.object({
        as: z.enum(['rider', 'driver']).default('rider'),
        limit: z.coerce.number().int().min(1).max(50).default(20),
        before: z.coerce.date().optional(),
      }),
      req.query,
    );
    const items = await rides.listRides(user.id, q.as, q.limit, q.before);
    return { items, nextBefore: items.length === q.limit ? items[items.length - 1].requestedAt : null };
  });

  app.get('/v1/rides/:id', async (req) => {
    const user = await authUser(req);
    const { id } = parse(uuidParam, req.params);
    return rides.getRide(id, user.id, user.is_admin);
  });

  app.post('/v1/rides/:id/cancel', async (req) => {
    const user = await authUser(req);
    const { id } = parse(uuidParam, req.params);
    const body = parse(z.object({ reason: z.string().max(300).optional(), riderNoShow: z.boolean().optional() }), req.body);
    return rides.cancel(id, user.id, body);
  });

  app.post('/v1/rides/:id/rate', async (req) => {
    const user = await authUser(req);
    const { id } = parse(uuidParam, req.params);
    const body = parse(z.object({ stars: z.number().int().min(1).max(5), comment: z.string().max(500).optional() }), req.body);
    return rides.rate(id, user.id, body.stars, body.comment);
  });

  // ---- Driver ----
  app.post('/v1/rides/:id/accept', async (req) => {
    const { user } = await authDriver(req);
    const { id } = parse(uuidParam, req.params);
    return rides.accept(id, user.id);
  });

  app.post('/v1/rides/:id/decline', async (req) => {
    const { user } = await authDriver(req);
    const { id } = parse(uuidParam, req.params);
    return rides.decline(id, user.id);
  });

  for (const action of ['arrived', 'start', 'complete'] as const) {
    app.post(`/v1/rides/:id/${action}`, async (req) => {
      const { user } = await authDriver(req);
      const { id } = parse(uuidParam, req.params);
      return rides.advance(id, user.id, action);
    });
  }
}

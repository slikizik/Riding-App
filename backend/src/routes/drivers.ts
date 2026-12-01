import type { FastifyInstance } from 'fastify';
import { z } from 'zod';
import { notFound } from '../lib/errors.js';
import { latLng, parse } from '../lib/validate.js';
import * as drivers from '../services/drivers.js';
import { handleDriverLocation } from '../services/realtime.js';
import { getPendingOffer } from '../services/rides.js';
import { authDriver, authUser } from './guards.js';

export async function driverRoutes(app: FastifyInstance) {
  app.post('/v1/drivers/apply', async (req, reply) => {
    const user = await authUser(req);
    const body = parse(
      z.object({
        licenseNumber: z.string().trim().min(3).max(40),
        vehicleMake: z.string().trim().min(1).max(40),
        vehicleModel: z.string().trim().min(1).max(40),
        vehicleColor: z.string().trim().min(1).max(30),
        vehiclePlate: z.string().trim().min(2).max(15),
        vehicleYear: z.number().int().min(1990).max(new Date().getFullYear() + 1).optional(),
        vehicleClass: z.string(),
      }),
      req.body,
    );
    reply.code(201);
    return drivers.toDriverDto(await drivers.apply(user.id, body));
  });

  app.get('/v1/drivers/me', async (req) => {
    const user = await authUser(req);
    const d = await drivers.getDriver(user.id);
    if (!d) throw notFound('Driver profile');
    return drivers.toDriverDto(d);
  });

  app.post('/v1/drivers/me/online', async (req) => {
    const { user } = await authDriver(req);
    await drivers.goOnline(user.id);
    return { online: true };
  });

  app.post('/v1/drivers/me/offline', async (req) => {
    const user = await authUser(req);
    await drivers.goOffline(user.id);
    return { online: false };
  });

  // HTTP fallback for location updates (e.g. from a background service when the socket is down)
  app.post('/v1/drivers/me/location', async (req) => {
    const { user } = await authDriver(req);
    const body = parse(
      latLng.extend({ heading: z.number().min(0).max(360).optional(), speed: z.number().min(0).optional() }),
      req.body,
    );
    await handleDriverLocation(user.id, body);
    return { ok: true };
  });

  app.get('/v1/drivers/me/offer', async (req) => {
    const { user } = await authDriver(req);
    return { offer: await getPendingOffer(user.id) };
  });

  app.get('/v1/drivers/me/earnings', async (req) => {
    const user = await authUser(req);
    const startOfDay = new Date();
    startOfDay.setHours(0, 0, 0, 0);
    const q = parse(
      z.object({ from: z.coerce.date().default(startOfDay), to: z.coerce.date().default(() => new Date(Date.now() + 1000)) }),
      req.query,
    );
    return drivers.earnings(user.id, q.from, q.to);
  });
}

import type { Server as HttpServer } from 'node:http';
import { createAdapter } from '@socket.io/redis-adapter';
import { Server } from 'socket.io';
import { z } from 'zod';
import { config } from '../config.js';
import { latLng } from '../lib/validate.js';
import { verifyAccessToken } from '../lib/tokens.js';
import { createRedis } from '../redis.js';
import { getUser } from './auth.js';
import { getDriver } from './drivers.js';
import * as locations from './locations.js';
import { emitToUser, Events, setSocketServer } from './notify.js';

const locationSchema = latLng.extend({
  heading: z.number().min(0).max(360).optional(),
  speed: z.number().min(0).optional(),
});

/** Stores a driver's position and forwards it to the rider of their current ride */
export async function handleDriverLocation(driverId: string, loc: z.infer<typeof locationSchema>) {
  const saved = await locations.updateLocation(driverId, loc);
  const active = await locations.getActiveRide(driverId);
  if (active) {
    emitToUser(active.riderId, Events.DRIVER_LOCATION, {
      rideId: active.rideId,
      lat: saved.lat,
      lng: saved.lng,
      heading: saved.heading,
      updatedAt: saved.ts,
    });
  }
}

/**
 * Socket.IO server. Apps connect with `auth: { token: <accessToken> }`.
 *
 * Client -> server:
 *   driver:location  {lat, lng, heading?, speed?}   (drivers, every 3-5 s)  ack: {ok} | {error}
 * Server -> client: see Events in notify.ts
 */
export function createSocketServer(httpServer: HttpServer) {
  const io = new Server(httpServer, {
    cors: { origin: config.CORS_ORIGIN === '*' ? true : config.CORS_ORIGIN.split(',') },
    pingInterval: 20_000,
    pingTimeout: 20_000,
  });
  const pub = createRedis();
  const sub = createRedis();
  io.adapter(createAdapter(pub, sub));

  io.use(async (socket, next) => {
    const token = socket.handshake.auth?.token as string | undefined;
    const userId = token ? verifyAccessToken(token) : null;
    if (!userId) return next(new Error('UNAUTHORIZED'));
    const user = await getUser(userId).catch(() => undefined);
    if (!user || user.is_blocked) return next(new Error('UNAUTHORIZED'));
    socket.data.userId = user.id;
    next();
  });

  io.on('connection', (socket) => {
    const userId = socket.data.userId as string;
    socket.join(`user:${userId}`);

    socket.on('driver:location', async (payload, ack?: (res: unknown) => void) => {
      const reply = typeof ack === 'function' ? ack : () => {};
      const parsed = locationSchema.safeParse(payload);
      if (!parsed.success) return reply({ error: 'INVALID_LOCATION' });
      try {
        // Re-check driver status at most once a minute rather than on every ping
        if (!socket.data.driverOkUntil || socket.data.driverOkUntil < Date.now()) {
          const driver = await getDriver(userId);
          if (driver?.status !== 'approved') return reply({ error: 'NOT_A_DRIVER' });
          socket.data.driverOkUntil = Date.now() + 60_000;
        }
        await handleDriverLocation(userId, parsed.data);
        reply({ ok: true });
      } catch (err) {
        console.error('[socket] driver:location failed', err);
        reply({ error: 'INTERNAL' });
      }
    });
  });

  setSocketServer(io);
  return {
    io,
    async close() {
      setSocketServer(null);
      await io.close();
      pub.disconnect();
      sub.disconnect();
    },
  };
}

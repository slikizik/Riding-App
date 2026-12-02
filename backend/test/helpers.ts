import fs from 'node:fs';
import path from 'node:path';
import type { AddressInfo } from 'node:net';
import type { FastifyInstance } from 'fastify';
import { io as ioClient, type Socket } from 'socket.io-client';
import { buildApp } from '../src/app.js';
import { pool, query } from '../src/db.js';
import { redis } from '../src/redis.js';
import { createSocketServer } from '../src/services/realtime.js';
import { consoleSms } from '../src/services/sms.js';

export interface TestServer {
  app: FastifyInstance;
  url: string;
  close(): Promise<void>;
}

export async function startServer(): Promise<TestServer> {
  const app = await buildApp();
  const sockets = createSocketServer(app.server);
  await app.listen({ port: 0, host: '127.0.0.1' });
  const { port } = app.server.address() as AddressInfo;
  return {
    app,
    url: `http://127.0.0.1:${port}`,
    async close() {
      await sockets.close();
      await app.close();
    },
  };
}

export async function resetData() {
  await query(
    `TRUNCATE push_tokens, ride_events, ratings, payments, ride_offers, rides, drivers, refresh_tokens, otp_codes, users CASCADE`,
  );
  // Restore the standard Gaborone prices in case a test changed them
  await query(`UPDATE fare_configs SET surge_multiplier = 1, is_active = true`);
  await query(fs.readFileSync(path.join(import.meta.dirname, '../migrations/002_botswana_prices.sql'), 'utf8'));
  await redis.flushdb();
  consoleSms.sent.length = 0;
}

export async function closeAll() {
  await pool.end();
  redis.disconnect();
}

/** Small typed wrapper around app.inject */
export async function api(
  app: FastifyInstance,
  method: 'GET' | 'POST' | 'PUT' | 'PATCH' | 'DELETE',
  url: string,
  opts: { token?: string; body?: unknown } = {},
) {
  const res = await app.inject({
    method,
    url,
    headers: opts.token ? { authorization: `Bearer ${opts.token}` } : {},
    payload: opts.body as any,
  });
  return { status: res.statusCode, body: res.json() as any };
}

let phoneCounter = 1000;
export const nextPhone = () => `+267715${String(phoneCounter++).padStart(5, '0')}`;

export function lastCodeFor(phone: string) {
  const msg = [...consoleSms.sent].reverse().find((m) => m.to === phone);
  if (!msg) throw new Error(`no SMS sent to ${phone}`);
  return msg.message.match(/\d{6}/)![0];
}

export async function login(app: FastifyInstance, phone = nextPhone(), name?: string) {
  const r1 = await api(app, 'POST', '/v1/auth/otp/request', { body: { phone } });
  if (r1.status !== 200) throw new Error(`otp request failed: ${JSON.stringify(r1.body)}`);
  const r2 = await api(app, 'POST', '/v1/auth/otp/verify', { body: { phone, code: lastCodeFor(phone) } });
  if (r2.status !== 200) throw new Error(`otp verify failed: ${JSON.stringify(r2.body)}`);
  if (name) await api(app, 'PATCH', '/v1/me', { token: r2.body.accessToken, body: { name } });
  return { token: r2.body.accessToken as string, refreshToken: r2.body.refreshToken as string, user: r2.body.user, phone };
}

export async function makeAdmin(app: FastifyInstance) {
  const admin = await login(app, nextPhone(), 'Admin');
  await query('UPDATE users SET is_admin = true WHERE id = $1', [admin.user.id]);
  return admin;
}

let plateCounter = 100;
/** Registers a driver, approves them, puts them online at a location */
export async function onlineDriver(
  app: FastifyInstance,
  admin: { token: string },
  at: { lat: number; lng: number },
  opts: { name?: string; vehicleClass?: string } = {},
) {
  const d = await login(app, nextPhone(), opts.name ?? 'Driver');
  const applied = await api(app, 'POST', '/v1/drivers/apply', {
    token: d.token,
    body: {
      licenseNumber: `LIC${plateCounter}`,
      vehicleMake: 'Toyota',
      vehicleModel: 'Corolla',
      vehicleColor: 'White',
      vehiclePlate: `B ${plateCounter++} AAA`,
      vehicleYear: 2019,
      vehicleClass: opts.vehicleClass ?? 'economy',
    },
  });
  if (applied.status !== 201) throw new Error(`apply failed: ${JSON.stringify(applied.body)}`);
  const ok = await api(app, 'POST', `/v1/admin/drivers/${d.user.id}/approve`, { token: admin.token });
  if (ok.status !== 200) throw new Error(`approve failed: ${JSON.stringify(ok.body)}`);
  await api(app, 'POST', '/v1/drivers/me/location', { token: d.token, body: at });
  await api(app, 'POST', '/v1/drivers/me/online', { token: d.token });
  return d;
}

export function connect(url: string, token: string): Promise<Socket> {
  return new Promise((resolve, reject) => {
    const s = ioClient(url, { auth: { token }, transports: ['websocket'], reconnection: false });
    s.once('connect', () => resolve(s));
    s.once('connect_error', reject);
  });
}

export function nextEvent<T = any>(socket: Socket, event: string, timeoutMs = 3000): Promise<T> {
  return new Promise((resolve, reject) => {
    const t = setTimeout(() => reject(new Error(`timed out waiting for ${event}`)), timeoutMs);
    socket.once(event, (payload: T) => {
      clearTimeout(t);
      resolve(payload);
    });
  });
}

/** Collects every event of a type, for asserting what was (not) received */
export function collect<T = any>(socket: Socket, event: string): T[] {
  const items: T[] = [];
  socket.on(event, (p: T) => items.push(p));
  return items;
}

export const sleep = (ms: number) => new Promise((r) => setTimeout(r, ms));

// A few points in Gaborone for realistic distances
export const PLACES = {
  pickup: { lat: -24.6553, lng: 25.9087, address: 'Main Mall' },
  dropoff: { lat: -24.665, lng: 25.934, address: 'Riverwalk Mall' },
  near: { lat: -24.656, lng: 25.9095 }, // ~110 m from pickup
  mid: { lat: -24.66, lng: 25.913 }, // ~700 m
  far: { lat: -24.67, lng: 25.92 }, // ~2 km
  veryFar: { lat: -24.4, lng: 25.5 }, // Molepolole direction, outside dispatch radius
};

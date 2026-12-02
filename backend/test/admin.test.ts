import { afterAll, beforeAll, beforeEach, describe, expect, it } from 'vitest';
import { query } from '../src/db.js';
import { dispatchTick } from '../src/services/dispatcher.js';
import { api, closeAll, login, makeAdmin, onlineDriver, PLACES, resetData, startServer, type TestServer } from './helpers.js';

let server: TestServer;
let admin: Awaited<ReturnType<typeof makeAdmin>>;
beforeAll(async () => {
  server = await startServer();
});
afterAll(async () => {
  await server.close();
  await closeAll();
});
beforeEach(async () => {
  await resetData();
  admin = await makeAdmin(server.app);
});

describe('admin API for the admin page', () => {
  it('lists users with their role, rides and status, and finds them by name or phone', async () => {
    const rider = await login(server.app, undefined, 'Naledi');
    await onlineDriver(server.app, admin, PLACES.near, { name: 'Kabo' });
    const all = await api(server.app, 'GET', '/v1/admin/users', { token: admin.token });
    expect(all.body.items).toHaveLength(3);
    const found = await api(server.app, 'GET', '/v1/admin/users?search=nale', { token: admin.token });
    expect(found.body.items).toEqual([
      expect.objectContaining({ id: rider.user.id, name: 'Naledi', isBlocked: false, isAdmin: false, ridesAsRider: 0, driverStatus: null }),
    ]);
    const kabo = (await api(server.app, 'GET', '/v1/admin/users?search=Kabo', { token: admin.token })).body.items[0];
    expect(kabo.driverStatus).toBe('approved');
  });

  it('shows online drivers with name and plate, and only unfinished rides when asked', async () => {
    const rider = await login(server.app, undefined, 'Naledi');
    const d = await onlineDriver(server.app, admin, PLACES.near, { name: 'Kabo' });
    const ride = (await api(server.app, 'POST', '/v1/rides', {
      token: rider.token, body: { pickup: PLACES.pickup, dropoff: PLACES.dropoff, vehicleClass: 'economy' },
    })).body;
    await dispatchTick();
    await api(server.app, 'POST', `/v1/rides/${ride.id}/accept`, { token: d.token });

    const online = (await api(server.app, 'GET', '/v1/admin/drivers/online', { token: admin.token })).body.items;
    expect(online).toEqual([
      expect.objectContaining({ name: 'Kabo', vehicle: 'White Toyota Corolla', vehicleClass: 'economy', activeRide: { rideId: ride.id, riderId: rider.user.id } }),
    ]);
    expect(online[0].plate).toMatch(/^B \d+ AAA$/);
    expect(online[0].location.lat).toBeCloseTo(PLACES.near.lat);

    expect((await api(server.app, 'GET', '/v1/admin/rides?active=true', { token: admin.token })).body.items).toHaveLength(1);
    await api(server.app, 'POST', `/v1/rides/${ride.id}/cancel`, { token: rider.token, body: {} });
    expect((await api(server.app, 'GET', '/v1/admin/rides?active=true', { token: admin.token })).body.items).toHaveLength(0);
    expect((await api(server.app, 'GET', '/v1/admin/rides', { token: admin.token })).body.items).toHaveLength(1);
  });

  it('blocking a user also stops notifications to their phone', async () => {
    const rider = await login(server.app);
    await api(server.app, 'POST', '/v1/me/push-token', { token: rider.token, body: { token: 'phone-token-1', app: 'rider' } });
    await api(server.app, 'POST', `/v1/admin/users/${rider.user.id}/block`, { token: admin.token, body: {} });
    expect(await query('SELECT * FROM push_tokens')).toEqual([]);
  });

  it('only admins can use it', async () => {
    const someone = await login(server.app);
    expect((await api(server.app, 'GET', '/v1/admin/users', { token: someone.token })).status).toBe(403);
  });
});

describe('admin website', () => {
  it('serves the page with security headers', async () => {
    const res = await server.app.inject({ method: 'GET', url: '/admin/' });
    expect(res.statusCode).toBe(200);
    expect(res.headers['content-type']).toContain('text/html');
    expect(res.headers['content-security-policy']).toContain("frame-ancestors 'none'");
    expect(res.body).toContain('admin.js');
    expect((await server.app.inject({ method: 'GET', url: '/admin/admin.js' })).headers['content-type']).toContain('javascript');
    expect((await server.app.inject({ method: 'GET', url: '/admin/fonts/manrope.ttf' })).headers['content-type']).toBe('font/ttf');
    expect((await server.app.inject({ method: 'GET', url: '/admin' })).statusCode).toBe(302);
    const root = await server.app.inject({ method: 'GET', url: '/' });
    expect(root.statusCode).toBe(302);
    expect(root.headers.location).toBe('/admin/');
  });

  it("doesn't serve files outside the admin folder", async () => {
    for (const url of ['/admin/..%2f.env', '/admin/../package.json', '/admin/%2e%2e/src/config.ts', '/admin/nope.html']) {
      expect((await server.app.inject({ method: 'GET', url })).statusCode).toBe(404);
    }
  });
});

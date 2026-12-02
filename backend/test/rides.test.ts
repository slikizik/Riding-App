import { afterAll, afterEach, beforeAll, beforeEach, describe, expect, it } from 'vitest';
import type { Socket } from 'socket.io-client';
import { query } from '../src/db.js';
import { dispatchTick } from '../src/services/dispatcher.js';
import {
  api, closeAll, collect, connect, login, makeAdmin, nextEvent, onlineDriver, PLACES, resetData, sleep, startServer,
  type TestServer,
} from './helpers.js';

let server: TestServer;
let sockets: Socket[] = [];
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
afterEach(() => {
  sockets.forEach((s) => s.disconnect());
  sockets = [];
});

async function socketFor(token: string) {
  const s = await connect(server.url, token);
  sockets.push(s);
  return s;
}

async function requestRide(token: string, vehicleClass = 'economy') {
  const r = await api(server.app, 'POST', '/v1/rides', {
    token,
    body: { pickup: PLACES.pickup, dropoff: PLACES.dropoff, vehicleClass, paymentMethod: 'cash' },
  });
  if (r.status !== 201) throw new Error(`ride request failed: ${JSON.stringify(r.body)}`);
  return r.body;
}

const pendingOffers = (rideId: string) =>
  query<{ driver_id: string }>(`SELECT driver_id FROM ride_offers WHERE ride_id = $1 AND status = 'pending'`, [rideId]);

describe('full trip', () => {
  it('runs a ride from request to rating, with live updates on both phones', async () => {
    const { app } = server;
    const rider = await login(app, undefined, 'Thandi');
    const driver = await onlineDriver(app, admin, PLACES.near, { name: 'Sipho' });
    const riderSocket = await socketFor(rider.token);
    const driverSocket = await socketFor(driver.token);

    // Estimate shows a price per vehicle class
    const est = await api(app, 'POST', '/v1/rides/estimate', {
      token: rider.token,
      body: { pickup: PLACES.pickup, dropoff: PLACES.dropoff },
    });
    expect(est.status).toBe(200);
    expect(est.body.options.map((o: any) => o.vehicleClass)).toEqual(['economy', 'comfort', 'xl']);
    // The driver ~150 m away drives Economy; no Comfort or XL cars are online
    expect(est.body.options.map((o: any) => o.etaMinutes)).toEqual([1, null, null]);
    const economyFare = est.body.options[0].fare;

    // Request: the server sets the price, and the driver gets an offer
    const ride = await requestRide(rider.token);
    expect(ride.status).toBe('searching');
    expect(ride.fare).toBe(economyFare);

    const offerP = nextEvent(driverSocket, 'ride:offer');
    await dispatchTick();
    const offer = await offerP;
    expect(offer.rideId).toBe(ride.id);
    expect(offer.fare).toBe(economyFare);
    expect(offer.rider.name).toBe('Thandi');
    expect(offer.distanceToPickupM).toBeLessThan(300);
    expect(offer.commission).toBe(Math.round(economyFare * 0.15));
    expect(offer.driverEarnings).toBe(economyFare - Math.round(economyFare * 0.15));
    expect(offer.expiresInSeconds).toBeGreaterThan(10);
    expect(offer.expiresInSeconds).toBeLessThanOrEqual(15);
    expect(offer).not.toHaveProperty('rider.phone'); // no contact details before accepting

    // App reopened mid-offer: the offer can be fetched again
    const pending = await api(app, 'GET', '/v1/drivers/me/offer', { token: driver.token });
    expect(pending.body.offer.rideId).toBe(ride.id);

    // Accept: rider sees driver, car and phone number
    const assignedP = nextEvent(riderSocket, 'ride:updated');
    const accepted = await api(app, 'POST', `/v1/rides/${ride.id}/accept`, { token: driver.token });
    expect(accepted.status).toBe(200);
    expect(accepted.body.rider.phone).toBe(rider.phone);
    const assigned = await assignedP;
    expect(assigned.status).toBe('driver_assigned');
    expect(assigned.driver.name).toBe('Sipho');
    expect(assigned.driver.phone).toBe(driver.phone);
    expect(assigned.driver.vehicle.model).toBe('Corolla');
    expect(assigned.driverLocation.lat).toBeCloseTo(PLACES.near.lat);

    // Live tracking: driver's position goes to the rider over the socket
    const locP = nextEvent(riderSocket, 'driver:location');
    const ack = await driverSocket.emitWithAck('driver:location', { lat: -33.9255, lng: 18.4245, heading: 90 });
    expect(ack).toEqual({ ok: true });
    const loc = await locP;
    expect(loc).toMatchObject({ rideId: ride.id, lat: -33.9255, lng: 18.4245, heading: 90 });

    // Arrive -> start -> complete, each pushed to the rider
    for (const [action, status] of [
      ['arrived', 'driver_arrived'],
      ['start', 'in_progress'],
      ['complete', 'completed'],
    ] as const) {
      const p = nextEvent(riderSocket, 'ride:updated');
      const r = await api(app, 'POST', `/v1/rides/${ride.id}/${action}`, { token: driver.token });
      expect(r.status).toBe(200);
      expect((await p).status).toBe(status);
    }

    // Steps can't be repeated or skipped
    expect((await api(app, 'POST', `/v1/rides/${ride.id}/start`, { token: driver.token })).status).toBe(409);

    // After the trip, phone numbers are hidden again and location stops flowing to the rider
    const done = await api(app, 'GET', `/v1/rides/${ride.id}`, { token: rider.token });
    expect(done.body.status).toBe('completed');
    expect(done.body.driver.phone).toBeUndefined();
    const leaked = collect(riderSocket, 'driver:location');
    await driverSocket.emitWithAck('driver:location', { lat: -33.9, lng: 18.42 });
    await sleep(100);
    expect(leaked).toHaveLength(0);

    // Ratings both ways, once each
    expect((await api(app, 'POST', `/v1/rides/${ride.id}/rate`, { token: rider.token, body: { stars: 5 } })).status).toBe(200);
    expect((await api(app, 'POST', `/v1/rides/${ride.id}/rate`, { token: rider.token, body: { stars: 1 } })).status).toBe(409);
    expect((await api(app, 'POST', `/v1/rides/${ride.id}/rate`, { token: driver.token, body: { stars: 4 } })).status).toBe(200);
    expect((await api(app, 'GET', '/v1/drivers/me', { token: driver.token })).body.rating).toBe(5);
    expect((await api(app, 'GET', '/v1/me', { token: rider.token })).body.rating).toBe(4);

    // Earnings: cash collected, platform commission owed
    const earn = await api(app, 'GET', '/v1/drivers/me/earnings', { token: driver.token });
    expect(earn.body).toMatchObject({ rides: 1, gross: economyFare, commission: Math.round(economyFare * 0.15) });

    // History for both sides
    const riderHistory = await api(app, 'GET', '/v1/rides?as=rider', { token: rider.token });
    expect(riderHistory.body.items).toHaveLength(1);
    const driverHistory = await api(app, 'GET', '/v1/rides?as=driver', { token: driver.token });
    expect(driverHistory.body.items[0].id).toBe(ride.id);

    // Admin can see the full audit trail
    const audit = await api(app, 'GET', `/v1/admin/rides/${ride.id}`, { token: admin.token });
    expect(audit.body.events.map((e: any) => e.type)).toEqual([
      'requested', 'offered', 'driver_assigned', 'driver_arrived', 'in_progress', 'completed',
    ]);
    expect(audit.body.payment).toMatchObject({ method: 'cash', status: 'paid' });
  });
});

describe('dispatch', () => {
  it('offers the closest driver first, then the next one after a decline', async () => {
    const { app } = server;
    const rider = await login(app);
    const far = await onlineDriver(app, admin, PLACES.far);
    const near = await onlineDriver(app, admin, PLACES.near);
    const mid = await onlineDriver(app, admin, PLACES.mid);
    const ride = await requestRide(rider.token);

    await dispatchTick();
    expect((await pendingOffers(ride.id)).map((o) => o.driver_id)).toEqual([near.user.id]);

    await api(app, 'POST', `/v1/rides/${ride.id}/decline`, { token: near.token });
    await dispatchTick();
    expect((await pendingOffers(ride.id)).map((o) => o.driver_id)).toEqual([mid.user.id]);

    // The driver who declined can't accept any more
    expect((await api(app, 'POST', `/v1/rides/${ride.id}/accept`, { token: near.token })).status).toBe(409);
    void far;
  });

  it('moves on when a driver ignores the offer', async () => {
    const { app } = server;
    const rider = await login(app);
    const near = await onlineDriver(app, admin, PLACES.near);
    const mid = await onlineDriver(app, admin, PLACES.mid);
    const nearSocket = await socketFor(near.token);
    const ride = await requestRide(rider.token);
    await dispatchTick();

    await query(`UPDATE ride_offers SET expires_at = now() - interval '10 seconds' WHERE ride_id = $1`, [ride.id]);
    const revokedP = nextEvent(nearSocket, 'ride:offer_revoked');
    await dispatchTick();
    expect(await revokedP).toEqual({ rideId: ride.id, reason: 'expired' });
    expect((await pendingOffers(ride.id)).map((o) => o.driver_id)).toEqual([mid.user.id]);
    expect((await api(app, 'POST', `/v1/rides/${ride.id}/accept`, { token: near.token })).status).toBe(409);
  });

  it('skips drivers who are offline, busy, far away, unapproved or in another vehicle class', async () => {
    const { app } = server;
    const rider = await login(app);
    const offline = await onlineDriver(app, admin, PLACES.near);
    await api(app, 'POST', '/v1/drivers/me/offline', { token: offline.token });
    await onlineDriver(app, admin, PLACES.near, { vehicleClass: 'comfort' });
    await onlineDriver(app, admin, PLACES.veryFar);
    const suspended = await onlineDriver(app, admin, PLACES.near);
    await api(app, 'POST', `/v1/admin/drivers/${suspended.user.id}/suspend`, { token: admin.token, body: {} });

    const ride = await requestRide(rider.token);
    await dispatchTick();
    expect(await pendingOffers(ride.id)).toHaveLength(0);

    // A suitable driver appears: the ride is offered on the next tick
    const good = await onlineDriver(app, admin, PLACES.far);
    await dispatchTick();
    expect((await pendingOffers(ride.id)).map((o) => o.driver_id)).toEqual([good.user.id]);
  });

  it('skips drivers whose location is stale (app killed, no signal)', async () => {
    const { app } = server;
    const rider = await login(app);
    const stale = await onlineDriver(app, admin, PLACES.near);
    const { redis } = await import('../src/redis.js');
    await redis.zadd('drivers:seen', Date.now() - 5 * 60_000, stale.user.id);
    const ride = await requestRide(rider.token);
    await dispatchTick();
    expect(await pendingOffers(ride.id)).toHaveLength(0);
  });

  it('gives a driver only one offer at a time', async () => {
    const { app } = server;
    const r1 = await login(app);
    const r2 = await login(app);
    const d = await onlineDriver(app, admin, PLACES.near);
    const ride1 = await requestRide(r1.token);
    const ride2 = await requestRide(r2.token);
    await dispatchTick();
    const offers = await query(`SELECT ride_id FROM ride_offers WHERE driver_id = $1 AND status = 'pending'`, [d.user.id]);
    expect(offers).toHaveLength(1);
    expect(offers[0].ride_id).toBe(ride1.id); // oldest request first
    void ride2;
  });

  it('gives up after the search timeout and tells the rider', async () => {
    const { app } = server;
    const rider = await login(app);
    const riderSocket = await socketFor(rider.token);
    const ride = await requestRide(rider.token);
    await query(`UPDATE rides SET search_started_at = now() - interval '10 minutes' WHERE id = $1`, [ride.id]);
    const p = nextEvent(riderSocket, 'ride:updated');
    await dispatchTick();
    expect((await p).status).toBe('no_drivers');
    // Rider can request again
    await requestRide(rider.token);
  });

  it('only one of two drivers racing to accept gets the ride', async () => {
    const { app } = server;
    const rider = await login(app);
    const d1 = await onlineDriver(app, admin, PLACES.near);
    const d2 = await onlineDriver(app, admin, PLACES.mid);
    const ride = await requestRide(rider.token);
    await dispatchTick();
    // d2 tries to accept without having the offer
    const results = await Promise.all([
      api(app, 'POST', `/v1/rides/${ride.id}/accept`, { token: d1.token }),
      api(app, 'POST', `/v1/rides/${ride.id}/accept`, { token: d2.token }),
      api(app, 'POST', `/v1/rides/${ride.id}/accept`, { token: d1.token }),
    ]);
    expect(results.map((r) => r.status).sort()).toEqual([200, 409, 409]);
    const final = await api(app, 'GET', `/v1/rides/${ride.id}`, { token: rider.token });
    expect(final.body.driver.id).toBe(d1.user.id);
  });
});

describe('cancellations', () => {
  it('rider cancels while searching: offer is withdrawn from the driver', async () => {
    const { app } = server;
    const rider = await login(app);
    const d = await onlineDriver(app, admin, PLACES.near);
    const dSocket = await socketFor(d.token);
    const ride = await requestRide(rider.token);
    await dispatchTick();

    const revokedP = nextEvent(dSocket, 'ride:offer_revoked');
    const r = await api(app, 'POST', `/v1/rides/${ride.id}/cancel`, { token: rider.token, body: { reason: 'changed plans' } });
    expect(r.body.status).toBe('cancelled');
    expect(r.body.cancelledBy).toBe('rider');
    expect(await revokedP).toEqual({ rideId: ride.id, reason: 'cancelled' });
    expect((await api(app, 'POST', `/v1/rides/${ride.id}/accept`, { token: d.token })).status).toBe(409);
  });

  it('rider cancels after a driver accepted: driver is told and freed up', async () => {
    const { app } = server;
    const rider = await login(app);
    const d = await onlineDriver(app, admin, PLACES.near);
    const dSocket = await socketFor(d.token);
    const ride = await requestRide(rider.token);
    await dispatchTick();
    await api(app, 'POST', `/v1/rides/${ride.id}/accept`, { token: d.token });

    const p = nextEvent(dSocket, 'ride:updated');
    await api(app, 'POST', `/v1/rides/${ride.id}/cancel`, { token: rider.token, body: {} });
    expect((await p).status).toBe('cancelled');

    // Driver can get the next ride
    const rider2 = await login(app);
    const ride2 = await requestRide(rider2.token);
    await dispatchTick();
    expect((await pendingOffers(ride2.id)).map((o) => o.driver_id)).toEqual([d.user.id]);
  });

  it('rider cannot cancel once the trip has started', async () => {
    const { app } = server;
    const rider = await login(app);
    const d = await onlineDriver(app, admin, PLACES.near);
    const ride = await requestRide(rider.token);
    await dispatchTick();
    await api(app, 'POST', `/v1/rides/${ride.id}/accept`, { token: d.token });
    await api(app, 'POST', `/v1/rides/${ride.id}/arrived`, { token: d.token });
    await api(app, 'POST', `/v1/rides/${ride.id}/start`, { token: d.token });
    expect((await api(app, 'POST', `/v1/rides/${ride.id}/cancel`, { token: rider.token, body: {} })).status).toBe(409);
  });

  it('driver drops a ride: rider is matched with someone else', async () => {
    const { app } = server;
    const rider = await login(app);
    const d1 = await onlineDriver(app, admin, PLACES.near);
    const d2 = await onlineDriver(app, admin, PLACES.mid);
    const riderSocket = await socketFor(rider.token);
    const ride = await requestRide(rider.token);
    await dispatchTick();
    await api(app, 'POST', `/v1/rides/${ride.id}/accept`, { token: d1.token });

    const p = nextEvent(riderSocket, 'ride:updated');
    const r = await api(app, 'POST', `/v1/rides/${ride.id}/cancel`, { token: d1.token, body: { reason: 'flat tyre' } });
    expect(r.status).toBe(200);
    expect((await p).status).toBe('searching');

    await dispatchTick();
    expect((await pendingOffers(ride.id)).map((o) => o.driver_id)).toEqual([d2.user.id]);
    await api(app, 'POST', `/v1/rides/${ride.id}/accept`, { token: d2.token });
    const final = await api(app, 'GET', `/v1/rides/${ride.id}`, { token: rider.token });
    expect(final.body.driver.id).toBe(d2.user.id);
  });

  it('driver can report a no-show only after waiting at pickup', async () => {
    const { app } = server;
    const rider = await login(app);
    const d = await onlineDriver(app, admin, PLACES.near);
    const ride = await requestRide(rider.token);
    await dispatchTick();
    await api(app, 'POST', `/v1/rides/${ride.id}/accept`, { token: d.token });
    await api(app, 'POST', `/v1/rides/${ride.id}/arrived`, { token: d.token });

    const early = await api(app, 'POST', `/v1/rides/${ride.id}/cancel`, { token: d.token, body: { riderNoShow: true } });
    expect(early.body.error.code).toBe('NO_SHOW_TOO_EARLY');

    await query(`UPDATE rides SET arrived_at = now() - interval '6 minutes' WHERE id = $1`, [ride.id]);
    const ok = await api(app, 'POST', `/v1/rides/${ride.id}/cancel`, { token: d.token, body: { riderNoShow: true } });
    expect(ok.body).toMatchObject({ status: 'cancelled', cancelledBy: 'driver', cancelReason: 'rider_no_show' });
  });
});

describe('car arrival times in estimates', () => {
  it('uses the nearest free car of each type and ignores busy ones', async () => {
    const { app } = server;
    const rider = await login(app);
    const near = await onlineDriver(app, admin, PLACES.near);
    await onlineDriver(app, admin, PLACES.far); // ~2 km
    await onlineDriver(app, admin, PLACES.mid, { vehicleClass: 'comfort' });
    const est = async () =>
      (await api(app, 'POST', '/v1/rides/estimate', { token: rider.token, body: { pickup: PLACES.pickup, dropoff: PLACES.dropoff } })).body
        .options.map((o: any) => o.etaMinutes);
    const [economy, comfort, xl] = await est();
    expect(economy).toBe(1);
    expect(comfort).toBeGreaterThanOrEqual(2);
    expect(xl).toBeNull();

    // The nearest Economy driver takes a ride: the next one is further away
    const other = await login(app);
    const ride = (await api(app, 'POST', '/v1/rides', { token: other.token, body: { pickup: PLACES.pickup, dropoff: PLACES.dropoff, vehicleClass: 'economy' } })).body;
    await dispatchTick();
    await api(app, 'POST', `/v1/rides/${ride.id}/accept`, { token: near.token });
    expect((await est())[0]).toBeGreaterThan(3);
  });
});

describe('rules and permissions', () => {
  it('one open ride per rider', async () => {
    const rider = await login(server.app);
    await requestRide(rider.token);
    const r = await api(server.app, 'POST', '/v1/rides', {
      token: rider.token,
      body: { pickup: PLACES.pickup, dropoff: PLACES.dropoff, vehicleClass: 'economy' },
    });
    expect(r.status).toBe(409);
    expect(r.body.error.code).toBe('RIDE_ALREADY_ACTIVE');
    const active = await api(server.app, 'GET', '/v1/rides/active', { token: rider.token });
    expect(active.body.ride.status).toBe('searching');
  });

  it('rejects bad ride requests', async () => {
    const { app } = server;
    const rider = await login(app);
    const send = (body: unknown) => api(app, 'POST', '/v1/rides', { token: rider.token, body });
    expect((await send({ pickup: PLACES.pickup, dropoff: PLACES.pickup, vehicleClass: 'economy' })).body.error.code).toBe('TRIP_TOO_SHORT');
    expect((await send({ pickup: PLACES.pickup, dropoff: PLACES.dropoff, vehicleClass: 'helicopter' })).body.error.code).toBe('INVALID_VEHICLE_CLASS');
    expect((await send({ pickup: PLACES.pickup, dropoff: PLACES.dropoff, vehicleClass: 'economy', paymentMethod: 'card' })).body.error.code).toBe('PAYMENT_METHOD_UNAVAILABLE');
    expect((await send({ pickup: { lat: 200, lng: 0 }, dropoff: PLACES.dropoff, vehicleClass: 'economy' })).body.error.code).toBe('VALIDATION_ERROR');
  });

  it('other users cannot see or act on a ride', async () => {
    const { app } = server;
    const rider = await login(app);
    const stranger = await login(app);
    const d = await onlineDriver(app, admin, PLACES.near);
    const other = await onlineDriver(app, admin, PLACES.far);
    const ride = await requestRide(rider.token);
    await dispatchTick();
    await api(app, 'POST', `/v1/rides/${ride.id}/accept`, { token: d.token });

    expect((await api(app, 'GET', `/v1/rides/${ride.id}`, { token: stranger.token })).status).toBe(404);
    expect((await api(app, 'POST', `/v1/rides/${ride.id}/cancel`, { token: stranger.token, body: {} })).status).toBe(404);
    expect((await api(app, 'POST', `/v1/rides/${ride.id}/arrived`, { token: other.token })).status).toBe(404);
    // A rider can't use driver endpoints
    expect((await api(app, 'POST', `/v1/rides/${ride.id}/arrived`, { token: rider.token })).status).toBe(403);
    // Non-admins can't use admin endpoints
    expect((await api(app, 'GET', '/v1/admin/rides', { token: rider.token })).status).toBe(403);
  });

  it('drivers must be approved before going online', async () => {
    const { app } = server;
    const d = await login(app);
    await api(app, 'POST', '/v1/drivers/apply', {
      token: d.token,
      body: { licenseNumber: 'LIC001', vehicleMake: 'VW', vehicleModel: 'Polo', vehicleColor: 'Blue', vehiclePlate: 'b 123  abc', vehicleClass: 'economy' },
    });
    expect((await api(app, 'POST', '/v1/drivers/me/online', { token: d.token })).status).toBe(403);
    const pending = await api(app, 'GET', '/v1/admin/drivers?status=pending', { token: admin.token });
    expect(pending.body.items.map((x: any) => x.userId)).toContain(d.user.id);
    expect(pending.body.items[0].vehicle.plate).toBe('B 123 ABC');
  });

  it('the same car plate cannot be registered twice', async () => {
    const { app } = server;
    const body = { licenseNumber: 'LIC001', vehicleMake: 'VW', vehicleModel: 'Polo', vehicleColor: 'Blue', vehiclePlate: 'B 777 AAA', vehicleClass: 'economy' };
    const a = await login(app);
    const b = await login(app);
    expect((await api(app, 'POST', '/v1/drivers/apply', { token: a.token, body })).status).toBe(201);
    expect((await api(app, 'POST', '/v1/drivers/apply', { token: b.token, body })).body.error.code).toBe('PLATE_TAKEN');
  });

  it('admin price changes apply to new estimates', async () => {
    const { app } = server;
    const rider = await login(app);
    const before = await api(app, 'POST', '/v1/rides/estimate', { token: rider.token, body: { pickup: PLACES.pickup, dropoff: PLACES.dropoff } });
    const r = await api(app, 'PUT', '/v1/admin/fare-configs/economy', {
      token: admin.token,
      body: { displayName: 'Economy', baseFare: 1000, perKm: 800, perMinute: 80, minimumFare: 3000, bookingFee: 200, surgeMultiplier: 2, sortOrder: 1 },
    });
    expect(r.status).toBe(200);
    const after = await api(app, 'POST', '/v1/rides/estimate', { token: rider.token, body: { pickup: PLACES.pickup, dropoff: PLACES.dropoff } });
    expect(after.body.options[0].fare).toBeGreaterThan(before.body.options[0].fare);
    expect(after.body.options[0].surgeMultiplier).toBe(2);
  });

  it('admin stats', async () => {
    const r = await api(server.app, 'GET', '/v1/admin/stats', { token: admin.token });
    expect(r.status).toBe(200);
    expect(r.body).toHaveProperty('driversOnline');
  });

  it('sockets reject bad tokens', async () => {
    await expect(connect(server.url, 'bad')).rejects.toThrow('UNAUTHORIZED');
  });
});

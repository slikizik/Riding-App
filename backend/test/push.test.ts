import crypto from 'node:crypto';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import Fastify from 'fastify';
import { afterAll, afterEach, beforeAll, beforeEach, describe, expect, it } from 'vitest';
import { query } from '../src/db.js';
import { dispatchTick } from '../src/services/dispatcher.js';
import { FcmSender, flushPush, loadServiceAccount, setPushSender, type PushMessage, type PushSender } from '../src/services/push.js';
import { api, closeAll, login, makeAdmin, onlineDriver, PLACES, resetData, startServer, type TestServer } from './helpers.js';

// ---------------------------------------------------------------------------
// Sending through FCM, against a fake Google token endpoint and FCM API
// ---------------------------------------------------------------------------
describe('FcmSender', () => {
  const { privateKey, publicKey } = crypto.generateKeyPairSync('rsa', { modulusLength: 2048 });
  const fake = Fastify();
  const received: { auth?: string; body: any }[] = [];
  let assertion = '';
  let sa: ReturnType<typeof loadServiceAccount>;
  let base = '';

  beforeAll(async () => {
    fake.addContentTypeParser('application/x-www-form-urlencoded', { parseAs: 'string' }, (_r, body, done) =>
      done(null, Object.fromEntries(new URLSearchParams(body as string))),
    );
    fake.post('/token', async (req) => {
      assertion = (req.body as Record<string, string>).assertion;
      return { access_token: 'fake-access-token', expires_in: 3600 };
    });
    fake.post('/v1/projects/:project/messages:send', async (req, reply) => {
      received.push({ auth: req.headers.authorization, body: req.body });
      const token = (req.body as any).message.token;
      if (token === 'dead-token') return reply.code(404).send({ error: { status: 'NOT_FOUND', details: [{ errorCode: 'UNREGISTERED' }] } });
      return { name: 'projects/demo/messages/1' };
    });
    base = await fake.listen({ port: 0, host: '127.0.0.1' });
    sa = loadServiceAccount(
      JSON.stringify({
        project_id: 'demo-project',
        client_email: 'push@demo-project.iam.gserviceaccount.com',
        private_key: privateKey.export({ type: 'pkcs8', format: 'pem' }),
        token_uri: `${base}/token`,
      }),
    );
  });
  afterAll(() => fake.close());

  it('signs in with a service-account JWT and sends the message in FCM v1 format', async () => {
    const sender = new FcmSender(sa, base);
    const msg: PushMessage = { data: { type: 'ride_offer', rideId: 'r1' }, highPriority: true, ttlSeconds: 15, collapseKey: 'offer' };
    expect(await sender.send('good-token', msg)).toBe('ok');

    // The JWT is signed with the service account's key and asks for the messaging scope
    const [h, c, sig] = assertion.split('.');
    expect(crypto.verify('RSA-SHA256', Buffer.from(`${h}.${c}`), publicKey, Buffer.from(sig, 'base64url'))).toBe(true);
    const claims = JSON.parse(Buffer.from(c, 'base64url').toString());
    expect(claims).toMatchObject({
      iss: 'push@demo-project.iam.gserviceaccount.com',
      scope: 'https://www.googleapis.com/auth/firebase.messaging',
      aud: `${base}/token`,
    });

    expect(received[0].auth).toBe('Bearer fake-access-token');
    expect(received[0].body).toEqual({
      message: {
        token: 'good-token',
        data: { type: 'ride_offer', rideId: 'r1' },
        android: { priority: 'HIGH', ttl: '15s', collapse_key: 'offer' },
      },
    });
  });

  it('reports uninstalled apps so their tokens are dropped', async () => {
    expect(await new FcmSender(sa, base).send('dead-token', { data: {} })).toBe('invalid_token');
  });

  it('reads the service account as JSON, base64 or a file', () => {
    const json = JSON.stringify({ project_id: 'p', client_email: 'e@x', private_key: 'k' });
    expect(loadServiceAccount(json).project_id).toBe('p');
    expect(loadServiceAccount(Buffer.from(json).toString('base64')).project_id).toBe('p');
    const file = path.join(os.tmpdir(), `sa-${Date.now()}.json`);
    fs.writeFileSync(file, json);
    expect(loadServiceAccount(file).token_uri).toBe('https://oauth2.googleapis.com/token');
    fs.unlinkSync(file);
  });
});

// ---------------------------------------------------------------------------
// Which pushes go out during a ride
// ---------------------------------------------------------------------------
class RecordingSender implements PushSender {
  sent: { token: string; msg: PushMessage }[] = [];
  dead = new Set<string>();
  async send(token: string, msg: PushMessage) {
    this.sent.push({ token, msg });
    return this.dead.has(token) ? ('invalid_token' as const) : ('ok' as const);
  }
  to(token: string) {
    return this.sent.filter((s) => s.token === token).map((s) => s.msg.data);
  }
}

describe('ride pushes', () => {
  let server: TestServer;
  let admin: Awaited<ReturnType<typeof makeAdmin>>;
  let rec: RecordingSender;

  beforeAll(async () => {
    server = await startServer();
  });
  afterAll(async () => {
    setPushSender(null);
    await server.close();
    await closeAll();
  });
  beforeEach(async () => {
    await resetData();
    admin = await makeAdmin(server.app);
    rec = new RecordingSender();
    setPushSender(rec);
  });
  afterEach(() => setPushSender(null));

  async function setup() {
    const rider = await login(server.app, undefined, 'Naledi');
    const driver = await onlineDriver(server.app, admin, PLACES.near, { name: 'Kabo' });
    for (const [u, token, app] of [[rider, 'rider-phone', 'rider'], [driver, 'driver-phone', 'driver']] as const) {
      const r = await api(server.app, 'POST', '/v1/me/push-token', { token: u.token, body: { token, app } });
      expect(r.status).toBe(200);
    }
    const ride = (await api(server.app, 'POST', '/v1/rides', {
      token: rider.token,
      body: { pickup: PLACES.pickup, dropoff: PLACES.dropoff, vehicleClass: 'economy' },
    })).body;
    return { rider, driver, ride };
  }

  it('alerts the driver to a request and keeps the rider posted through the trip', async () => {
    const { driver, ride } = await setup();
    await dispatchTick();
    await flushPush();
    expect(rec.to('driver-phone')).toEqual([
      expect.objectContaining({ type: 'ride_offer', rideId: ride.id, title: 'New ride request · P35.00', expiresInSeconds: '15' }),
    ]);
    expect(rec.sent.find((s) => s.token === 'driver-phone')!.msg).toMatchObject({ highPriority: true, ttlSeconds: 15, collapseKey: 'offer' });

    for (const action of ['accept', 'arrived', 'start', 'complete']) {
      await api(server.app, 'POST', `/v1/rides/${ride.id}/${action}`, { token: driver.token });
    }
    await flushPush();
    const rider = rec.to('rider-phone');
    expect(rider.map((d) => d.event)).toEqual(['driver_assigned', 'driver_arrived', 'completed']);
    expect(rider[0].title).toBe('Kabo is on the way');
    expect(rider[0].body).toMatch(/White Toyota Corolla · B \d+ AAA/);
    expect(rider[2].body).toContain('P35.00');
  });

  it('tells the driver when the rider cancels, and withdraws pending offers', async () => {
    const { rider, driver, ride } = await setup();
    await dispatchTick();
    await api(server.app, 'POST', `/v1/rides/${ride.id}/accept`, { token: driver.token });
    await api(server.app, 'POST', `/v1/rides/${ride.id}/cancel`, { token: rider.token, body: {} });
    await flushPush();
    expect(rec.to('driver-phone').map((d) => d.type + ':' + (d.event ?? ''))).toEqual(['ride_offer:', 'ride_update:rider_cancelled']);
  });

  it('tells the rider when no driver was found', async () => {
    const rider = await login(server.app);
    await api(server.app, 'POST', '/v1/me/push-token', { token: rider.token, body: { token: 'rider-phone', app: 'rider' } });
    const ride = (await api(server.app, 'POST', '/v1/rides', {
      token: rider.token,
      body: { pickup: PLACES.pickup, dropoff: PLACES.dropoff, vehicleClass: 'economy' },
    })).body;
    await query(`UPDATE rides SET search_started_at = now() - interval '10 minutes' WHERE id = $1`, [ride.id]);
    await dispatchTick();
    await flushPush();
    expect(rec.to('rider-phone').map((d) => d.event)).toEqual(['no_drivers']);
  });

  it('forgets tokens of uninstalled apps, and on sign-out', async () => {
    const { rider } = await setup();
    rec.dead.add('driver-phone');
    await dispatchTick();
    await flushPush();
    expect(await query('SELECT token FROM push_tokens ORDER BY token')).toEqual([{ token: 'rider-phone' }]);

    await api(server.app, 'DELETE', '/v1/me/push-token', { token: rider.token, body: { token: 'rider-phone' } });
    expect(await query('SELECT token FROM push_tokens')).toEqual([]);
  });

  it('moves a phone token to whoever signs in on that phone', async () => {
    const a = await login(server.app);
    const b = await login(server.app);
    await api(server.app, 'POST', '/v1/me/push-token', { token: a.token, body: { token: 'shared-phone', app: 'rider' } });
    await api(server.app, 'POST', '/v1/me/push-token', { token: b.token, body: { token: 'shared-phone', app: 'rider' } });
    expect(await query('SELECT user_id FROM push_tokens')).toEqual([{ user_id: b.user.id }]);
  });
});

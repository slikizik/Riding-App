/**
 * End-to-end check against a running server, using the real dispatcher loop and sockets.
 *   SMS_LOG=server.log BASE_URL=http://localhost:3000 ADMIN_PHONE=+27... npx tsx scripts/smoke.ts
 * Reads SMS codes from the server log, so the server must run with SMS_PROVIDER=console.
 */
import fs from 'node:fs';
import { io } from 'socket.io-client';

const BASE = process.env.BASE_URL ?? 'http://localhost:3000';
const LOG = process.env.SMS_LOG!;
const ADMIN_PHONE = process.env.ADMIN_PHONE!;

async function call(method: string, path: string, token?: string, body?: unknown) {
  const res = await fetch(BASE + path, {
    method,
    headers: { 'content-type': 'application/json', ...(token ? { authorization: `Bearer ${token}` } : {}) },
    body: body ? JSON.stringify(body) : undefined,
  });
  const json = await res.json();
  if (!res.ok) throw new Error(`${method} ${path} -> ${res.status} ${JSON.stringify(json)}`);
  return json as any;
}

async function signIn(phone: string, name: string) {
  const { phone: e164 } = await call('POST', '/v1/auth/otp/request', undefined, { phone });
  await new Promise((r) => setTimeout(r, 200));
  const lines = fs.readFileSync(LOG, 'utf8').split('\n').filter((l) => l.includes(`to=${e164}`));
  const code = lines.at(-1)!.match(/code is (\d{6})/)![1];
  const s = await call('POST', '/v1/auth/otp/verify', undefined, { phone, code });
  await call('PATCH', '/v1/me', s.accessToken, { name });
  return s as { accessToken: string; user: { id: string } };
}

const step = (msg: string) => console.log(`✓ ${msg}`);
const t0 = Date.now();

const admin = await signIn(ADMIN_PHONE, 'Ops');
const rider = await signIn('+27825550101', 'Thandi');
const driver = await signIn('+27825550202', 'Sipho');
step('three users signed in with SMS codes');

await call('POST', '/v1/drivers/apply', driver.accessToken, {
  licenseNumber: 'DL-123456', vehicleMake: 'Toyota', vehicleModel: 'Corolla', vehicleColor: 'Silver',
  vehiclePlate: 'CA 123-456', vehicleYear: 2020, vehicleClass: 'economy',
});
await call('POST', `/v1/admin/drivers/${driver.user.id}/approve`, admin.accessToken, {});
step('driver applied and was approved by admin');

const connect = (token: string) =>
  new Promise<ReturnType<typeof io>>((resolve, reject) => {
    const s = io(BASE, { auth: { token }, transports: ['websocket'] });
    s.once('connect', () => resolve(s));
    s.once('connect_error', reject);
  });
const driverSock = await connect(driver.accessToken);
const riderSock = await connect(rider.accessToken);
await driverSock.emitWithAck('driver:location', { lat: -33.926, lng: 18.425 });
await call('POST', '/v1/drivers/me/online', driver.accessToken);
step('driver online over a live socket');

const est = await call('POST', '/v1/rides/estimate', rider.accessToken, {
  pickup: { lat: -33.9249, lng: 18.4241 }, dropoff: { lat: -33.9036, lng: 18.4207 },
});
step(`estimate: ${est.options.map((o: any) => `${o.displayName} R${o.fare / 100}`).join(', ')}`);

const offerP = new Promise<any>((r) => driverSock.once('ride:offer', r));
const ride = await call('POST', '/v1/rides', rider.accessToken, {
  pickup: { lat: -33.9249, lng: 18.4241, address: 'Greenmarket Square' },
  dropoff: { lat: -33.9036, lng: 18.4207, address: 'V&A Waterfront' },
  vehicleClass: 'economy', paymentMethod: 'cash',
});
const offer = await offerP;
step(`ride requested; dispatcher offered it to the driver ${offer.distanceToPickupM} m away (${Date.now() - t0} ms in)`);

const updates: string[] = [];
riderSock.on('ride:updated', (r: any) => updates.push(r.status));
let locations = 0;
riderSock.on('driver:location', () => locations++);

await call('POST', `/v1/rides/${ride.id}/accept`, driver.accessToken);
for (let i = 0; i < 3; i++) await driverSock.emitWithAck('driver:location', { lat: -33.926 + i * 0.0003, lng: 18.425 });
await call('POST', `/v1/rides/${ride.id}/arrived`, driver.accessToken);
await call('POST', `/v1/rides/${ride.id}/start`, driver.accessToken);
await call('POST', `/v1/rides/${ride.id}/complete`, driver.accessToken);
await new Promise((r) => setTimeout(r, 300));
step(`rider phone received: ${updates.join(' → ')} and ${locations} live location updates`);

await call('POST', `/v1/rides/${ride.id}/rate`, rider.accessToken, { stars: 5, comment: 'Great driver' });
const earn = await call('GET', '/v1/drivers/me/earnings', driver.accessToken);
step(`rated; driver earnings today: R${earn.gross / 100} fare, R${earn.commission / 100} commission, R${earn.net / 100} net`);

const stats = await call('GET', '/v1/admin/stats', admin.accessToken);
step(`admin stats: ${JSON.stringify(stats.ridesByStatus)}, ${stats.driversOnline} driver online`);

driverSock.disconnect();
riderSock.disconnect();

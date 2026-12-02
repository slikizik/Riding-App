import Fastify from 'fastify';
import { afterAll, beforeAll, describe, expect, it } from 'vitest';
import { decodePolyline, simplify } from '../src/services/routing.js';

describe('route shapes', () => {
  it('decodes Google polylines', () => {
    // Example from Google's polyline documentation
    expect(decodePolyline('_p~iF~ps|U_ulLnnqC_mqNvxq`@')).toEqual([
      [-120.2, 38.5],
      [-120.95, 40.7],
      [-126.453, 43.252],
    ]);
  });

  it('thins long routes but keeps both ends', () => {
    const pts = Array.from({ length: 1000 }, (_, i) => [i, i] as [number, number]);
    const out = simplify(pts, 100);
    expect(out).toHaveLength(100);
    expect(out[0]).toEqual([0, 0]);
    expect(out[99]).toEqual([999, 999]);
  });
});

// A fake OSRM server, to check the request and the shape we return
describe('GET /v1/route with OSRM', () => {
  const osrm = Fastify();
  let calls = 0;
  let app: Awaited<ReturnType<typeof import('../src/app.js').buildApp>>;
  let helpers: typeof import('./helpers.js');

  beforeAll(async () => {
    osrm.get('/route/v1/driving/*', async (req) => {
      calls++;
      expect((req.query as Record<string, string>).geometries).toBe('geojson');
      return {
        code: 'Ok',
        routes: [{ distance: 3775.8, duration: 339.1, geometry: { coordinates: [[25.9087, -24.6553], [25.92, -24.66], [25.934, -24.665]] } }],
      };
    });
    const url = await osrm.listen({ port: 0, host: '127.0.0.1' });
    // Load the app after setting the routing env
    const { config } = await import('../src/config.js');
    (config as { ROUTING_PROVIDER: string }).ROUTING_PROVIDER = 'osrm';
    (config as { OSRM_URL?: string }).OSRM_URL = url;
    helpers = await import('./helpers.js');
    await helpers.resetData();
    app = await (await import('../src/app.js')).buildApp();
  });

  afterAll(async () => {
    const { config } = await import('../src/config.js');
    (config as { ROUTING_PROVIDER: string }).ROUTING_PROVIDER = 'haversine';
    (config as { OSRM_URL?: string }).OSRM_URL = undefined;
    await app.close();
    await osrm.close();
    await helpers.closeAll();
  });

  it('returns road distance and the line to draw, and caches it', async () => {
    const u = await helpers.login(app);
    const q = '/v1/route?from=-24.6553,25.9087&to=-24.665,25.934';
    const r = await helpers.api(app, 'GET', q, { token: u.token });
    expect(r.status).toBe(200);
    expect(r.body).toMatchObject({ distanceM: 3776, durationS: 339, provider: 'osrm' });
    expect(r.body.coordinates).toHaveLength(3);
    await helpers.api(app, 'GET', q, { token: u.token });
    expect(calls).toBe(1);
  });

  it('needs sign-in and valid points', async () => {
    expect((await helpers.api(app, 'GET', '/v1/route?from=1,2&to=3,4')).status).toBe(401);
    const u = await helpers.login(app);
    expect((await helpers.api(app, 'GET', '/v1/route?from=abc&to=3,4', { token: u.token })).status).toBe(400);
  });
});

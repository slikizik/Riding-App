import { config } from '../config.js';
import { haversineMeters } from '../lib/geo.js';
import type { LatLng } from '../lib/validate.js';
import { redis } from '../redis.js';

export interface Route {
  distanceM: number;
  durationS: number;
  provider: string;
  /** The road to follow as [lng, lat] pairs, when the provider gives one */
  coordinates?: [number, number][];
}

// Straight-line distance adjusted for real roads. Good enough for development and as a
// fallback when the routing service is down; use OSRM or Google for real fares.
const ROAD_FACTOR = 1.35;
const AVG_CITY_SPEED_MPS = 30_000 / 3600; // 30 km/h
const MAX_POINTS = 400; // enough detail for a phone screen, small to send

export function estimateRouteHaversine(from: LatLng, to: LatLng): Route {
  const distanceM = Math.round(haversineMeters(from, to) * ROAD_FACTOR);
  return { distanceM, durationS: Math.round(distanceM / AVG_CITY_SPEED_MPS), provider: 'haversine' };
}

/** Keeps the first and last point and evenly spaced ones in between */
export function simplify(points: [number, number][], max = MAX_POINTS): [number, number][] {
  if (points.length <= max) return points;
  const step = (points.length - 1) / (max - 1);
  return Array.from({ length: max }, (_, i) => points[Math.round(i * step)]);
}

async function osrmRoute(from: LatLng, to: LatLng, withGeometry: boolean): Promise<Route> {
  if (!config.OSRM_URL) throw new Error('OSRM_URL is not set');
  const shape = withGeometry ? 'overview=full&geometries=geojson' : 'overview=false';
  const url = `${config.OSRM_URL.replace(/\/$/, '')}/route/v1/driving/${from.lng},${from.lat};${to.lng},${to.lat}?${shape}`;
  const res = await fetch(url, { signal: AbortSignal.timeout(5000), headers: { 'User-Agent': 'ride-backend/1.0' } });
  if (!res.ok) throw new Error(`OSRM ${res.status}`);
  const body = (await res.json()) as {
    code: string;
    routes?: { distance: number; duration: number; geometry?: { coordinates: [number, number][] } }[];
  };
  const r = body.routes?.[0];
  if (body.code !== 'Ok' || !r) throw new Error(`OSRM: ${body.code}`);
  return {
    distanceM: Math.round(r.distance),
    durationS: Math.round(r.duration),
    provider: 'osrm',
    coordinates: r.geometry ? simplify(r.geometry.coordinates) : undefined,
  };
}

/** Decodes Google's encoded polyline format into [lng, lat] pairs */
export function decodePolyline(encoded: string): [number, number][] {
  const points: [number, number][] = [];
  let index = 0;
  let lat = 0;
  let lng = 0;
  while (index < encoded.length) {
    for (const axis of [0, 1]) {
      let result = 0;
      let shift = 0;
      let b: number;
      do {
        b = encoded.charCodeAt(index++) - 63;
        result |= (b & 0x1f) << shift;
        shift += 5;
      } while (b >= 0x20);
      const delta = result & 1 ? ~(result >> 1) : result >> 1;
      if (axis === 0) lat += delta;
      else lng += delta;
    }
    points.push([lng / 1e5, lat / 1e5]);
  }
  return points;
}

async function googleRoute(from: LatLng, to: LatLng, withGeometry: boolean): Promise<Route> {
  if (!config.GOOGLE_MAPS_API_KEY) throw new Error('GOOGLE_MAPS_API_KEY is not set');
  const res = await fetch('https://routes.googleapis.com/directions/v2:computeRoutes', {
    method: 'POST',
    signal: AbortSignal.timeout(5000),
    headers: {
      'Content-Type': 'application/json',
      'X-Goog-Api-Key': config.GOOGLE_MAPS_API_KEY,
      'X-Goog-FieldMask': 'routes.distanceMeters,routes.duration' + (withGeometry ? ',routes.polyline.encodedPolyline' : ''),
    },
    body: JSON.stringify({
      origin: { location: { latLng: { latitude: from.lat, longitude: from.lng } } },
      destination: { location: { latLng: { latitude: to.lat, longitude: to.lng } } },
      travelMode: 'DRIVE',
      routingPreference: 'TRAFFIC_AWARE',
    }),
  });
  if (!res.ok) throw new Error(`Google Routes ${res.status}`);
  const body = (await res.json()) as {
    routes?: { distanceMeters: number; duration: string; polyline?: { encodedPolyline: string } }[];
  };
  const r = body.routes?.[0];
  if (!r) throw new Error('Google Routes: no route');
  return {
    distanceM: r.distanceMeters,
    durationS: parseInt(r.duration, 10),
    provider: 'google',
    coordinates: r.polyline ? simplify(decodePolyline(r.polyline.encodedPolyline)) : undefined,
  };
}

export async function getRoute(from: LatLng, to: LatLng, withGeometry = false): Promise<Route> {
  try {
    if (config.ROUTING_PROVIDER === 'osrm') return await osrmRoute(from, to, withGeometry);
    if (config.ROUTING_PROVIDER === 'google') return await googleRoute(from, to, withGeometry);
  } catch (err) {
    console.warn(`[routing] ${config.ROUTING_PROVIDER} failed, using straight-line estimate:`, (err as Error).message);
  }
  return estimateRouteHaversine(from, to);
}

/**
 * Route with road geometry for drawing on the map. Cached for two minutes by position
 * (rounded to ~10 m), so drivers' and riders' repeated requests don't hit the provider.
 */
export async function getRouteWithGeometry(from: LatLng, to: LatLng): Promise<Route> {
  const r4 = (n: number) => n.toFixed(4);
  const key = `route:${r4(from.lat)},${r4(from.lng)}:${r4(to.lat)},${r4(to.lng)}`;
  const cached = await redis.get(key).catch(() => null);
  if (cached) return JSON.parse(cached) as Route;
  const route = await getRoute(from, to, true);
  // Don't cache fallbacks: the provider may be back on the next request
  if (route.provider !== 'haversine') await redis.set(key, JSON.stringify(route), 'EX', 120).catch(() => {});
  return route;
}

import { config } from '../config.js';
import { haversineMeters } from '../lib/geo.js';
import type { LatLng } from '../lib/validate.js';

export interface Route {
  distanceM: number;
  durationS: number;
  provider: string;
}

// Straight-line distance adjusted for real roads. Good enough for development and as a
// fallback when the routing service is down; use OSRM or Google for real fares.
const ROAD_FACTOR = 1.35;
const AVG_CITY_SPEED_MPS = 30_000 / 3600; // 30 km/h

export function estimateRouteHaversine(from: LatLng, to: LatLng): Route {
  const distanceM = Math.round(haversineMeters(from, to) * ROAD_FACTOR);
  return { distanceM, durationS: Math.round(distanceM / AVG_CITY_SPEED_MPS), provider: 'haversine' };
}

async function osrmRoute(from: LatLng, to: LatLng): Promise<Route> {
  if (!config.OSRM_URL) throw new Error('OSRM_URL is not set');
  const url = `${config.OSRM_URL.replace(/\/$/, '')}/route/v1/driving/${from.lng},${from.lat};${to.lng},${to.lat}?overview=false`;
  const res = await fetch(url, { signal: AbortSignal.timeout(4000) });
  if (!res.ok) throw new Error(`OSRM ${res.status}`);
  const body = (await res.json()) as { code: string; routes?: { distance: number; duration: number }[] };
  const r = body.routes?.[0];
  if (body.code !== 'Ok' || !r) throw new Error(`OSRM: ${body.code}`);
  return { distanceM: Math.round(r.distance), durationS: Math.round(r.duration), provider: 'osrm' };
}

async function googleRoute(from: LatLng, to: LatLng): Promise<Route> {
  if (!config.GOOGLE_MAPS_API_KEY) throw new Error('GOOGLE_MAPS_API_KEY is not set');
  const res = await fetch('https://routes.googleapis.com/directions/v2:computeRoutes', {
    method: 'POST',
    signal: AbortSignal.timeout(4000),
    headers: {
      'Content-Type': 'application/json',
      'X-Goog-Api-Key': config.GOOGLE_MAPS_API_KEY,
      'X-Goog-FieldMask': 'routes.distanceMeters,routes.duration',
    },
    body: JSON.stringify({
      origin: { location: { latLng: { latitude: from.lat, longitude: from.lng } } },
      destination: { location: { latLng: { latitude: to.lat, longitude: to.lng } } },
      travelMode: 'DRIVE',
      routingPreference: 'TRAFFIC_AWARE',
    }),
  });
  if (!res.ok) throw new Error(`Google Routes ${res.status}`);
  const body = (await res.json()) as { routes?: { distanceMeters: number; duration: string }[] };
  const r = body.routes?.[0];
  if (!r) throw new Error('Google Routes: no route');
  return { distanceM: r.distanceMeters, durationS: parseInt(r.duration, 10), provider: 'google' };
}

export async function getRoute(from: LatLng, to: LatLng): Promise<Route> {
  try {
    if (config.ROUTING_PROVIDER === 'osrm') return await osrmRoute(from, to);
    if (config.ROUTING_PROVIDER === 'google') return await googleRoute(from, to);
  } catch (err) {
    console.warn(`[routing] ${config.ROUTING_PROVIDER} failed, using straight-line estimate:`, (err as Error).message);
  }
  return estimateRouteHaversine(from, to);
}

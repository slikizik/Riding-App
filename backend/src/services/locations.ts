import { config } from '../config.js';
import { redis } from '../redis.js';

/**
 * Live driver positions live in Redis, not Postgres: drivers ping every few seconds and
 * only the latest position matters for matching.
 *
 *   drivers:online      SET   driver ids that want ride offers
 *   drivers:geo         GEO   positions of online drivers (used for nearest-driver search)
 *   drivers:seen        ZSET  driver id -> last ping time (ms); stale drivers are skipped
 *   driver:loc:<id>     HASH  latest position of any driver (also used to track active trips)
 *   driver:active:<id>  STR   JSON {rideId, riderId} while the driver has an assigned ride
 */
const ONLINE = 'drivers:online';
const GEO = 'drivers:geo';
const SEEN = 'drivers:seen';
const locKey = (id: string) => `driver:loc:${id}`;
const activeKey = (id: string) => `driver:active:${id}`;

export interface DriverLocation {
  lat: number;
  lng: number;
  heading?: number;
  speed?: number;
  ts: number;
}

export async function setOnline(driverId: string) {
  await redis.sadd(ONLINE, driverId);
  const loc = await getLocation(driverId);
  if (loc && isFresh(loc.ts)) {
    await redis.multi().geoadd(GEO, loc.lng, loc.lat, driverId).zadd(SEEN, loc.ts, driverId).exec();
  }
}

export async function setOffline(driverId: string) {
  await redis.multi().srem(ONLINE, driverId).zrem(GEO, driverId).zrem(SEEN, driverId).exec();
}

export async function isOnline(driverId: string) {
  return (await redis.sismember(ONLINE, driverId)) === 1;
}

export async function onlineDriverIds() {
  return redis.smembers(ONLINE);
}

export async function updateLocation(driverId: string, loc: Omit<DriverLocation, 'ts'>) {
  const ts = Date.now();
  const m = redis.multi();
  m.hset(locKey(driverId), {
    lat: loc.lat,
    lng: loc.lng,
    heading: loc.heading ?? '',
    speed: loc.speed ?? '',
    ts,
  });
  m.expire(locKey(driverId), 24 * 3600);
  await m.exec();
  if (await isOnline(driverId)) {
    await redis.multi().geoadd(GEO, loc.lng, loc.lat, driverId).zadd(SEEN, ts, driverId).exec();
  }
  return { ...loc, ts };
}

export async function getLocation(driverId: string): Promise<DriverLocation | null> {
  const h = await redis.hgetall(locKey(driverId));
  if (!h.lat) return null;
  return {
    lat: Number(h.lat),
    lng: Number(h.lng),
    heading: h.heading ? Number(h.heading) : undefined,
    speed: h.speed ? Number(h.speed) : undefined,
    ts: Number(h.ts),
  };
}

const isFresh = (ts: number) => Date.now() - ts < config.DRIVER_LOCATION_STALE_SECONDS * 1000;

/** Online drivers with a recent position near a point, closest first */
export async function findNearbyDrivers(
  lat: number,
  lng: number,
  radiusM: number,
  limit = 20,
): Promise<{ driverId: string; distanceM: number }[]> {
  const raw = (await redis.call(
    'GEOSEARCH', GEO, 'FROMLONLAT', lng, lat, 'BYRADIUS', radiusM, 'm', 'ASC', 'COUNT', limit * 2, 'WITHDIST',
  )) as [string, string][];
  if (!raw.length) return [];
  const seen = await redis.zmscore(SEEN, ...raw.map(([id]) => id));
  return raw
    .map(([driverId, dist], i) => ({ driverId, distanceM: Math.round(Number(dist)), ts: Number(seen[i] ?? 0) }))
    .filter((d) => isFresh(d.ts))
    .slice(0, limit)
    .map(({ driverId, distanceM }) => ({ driverId, distanceM }));
}

/** Removes drivers that stopped pinging from the search index (they stay "online" and reappear on next ping) */
export async function pruneStaleDrivers() {
  const cutoff = Date.now() - config.DRIVER_LOCATION_STALE_SECONDS * 1000;
  const stale = await redis.zrangebyscore(SEEN, '-inf', cutoff);
  if (stale.length) await redis.multi().zrem(GEO, ...stale).zrem(SEEN, ...stale).exec();
  return stale.length;
}

export async function setActiveRide(driverId: string, rideId: string, riderId: string) {
  await redis.set(activeKey(driverId), JSON.stringify({ rideId, riderId }), 'EX', 24 * 3600);
}

export async function clearActiveRide(driverId: string) {
  await redis.del(activeKey(driverId));
}

export async function getActiveRide(driverId: string): Promise<{ rideId: string; riderId: string } | null> {
  const v = await redis.get(activeKey(driverId));
  return v ? JSON.parse(v) : null;
}

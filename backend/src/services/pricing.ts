import { query, queryOne, type Db } from '../db.js';

export interface FareConfig {
  vehicle_class: string;
  display_name: string;
  seats: number;
  base_fare: number;
  per_km: number;
  per_minute: number;
  minimum_fare: number;
  booking_fee: number;
  surge_multiplier: number;
  sort_order: number;
  is_active: boolean;
}

// Fares are rounded up to a whole currency unit (100 minor units) so riders see clean prices
const ROUND_TO = 100;

export function calculateFare(cfg: FareConfig, distanceM: number, durationS: number): number {
  const trip = cfg.base_fare + (cfg.per_km * distanceM) / 1000 + (cfg.per_minute * durationS) / 60;
  const surged = trip * cfg.surge_multiplier;
  const total = Math.max(surged, cfg.minimum_fare) + cfg.booking_fee;
  return Math.ceil(total / ROUND_TO) * ROUND_TO;
}

export function listActiveFareConfigs(db?: Db) {
  return query<FareConfig>('SELECT * FROM fare_configs WHERE is_active ORDER BY sort_order, vehicle_class', [], db);
}

export function getFareConfig(vehicleClass: string, db?: Db) {
  return queryOne<FareConfig>('SELECT * FROM fare_configs WHERE vehicle_class = $1', [vehicleClass], db);
}

export function commissionFor(amount: number, percent: number) {
  return Math.round((amount * percent) / 100);
}

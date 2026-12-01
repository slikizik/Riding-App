import { query, queryOne } from '../db.js';
import { badRequest, conflict, forbidden, notFound } from '../lib/errors.js';
import * as locations from './locations.js';
import { getFareConfig } from './pricing.js';

export interface DriverRow {
  user_id: string;
  status: 'pending' | 'approved' | 'rejected' | 'suspended';
  status_reason: string | null;
  license_number: string;
  vehicle_make: string;
  vehicle_model: string;
  vehicle_color: string;
  vehicle_plate: string;
  vehicle_year: number | null;
  vehicle_class: string;
  rating_avg: number | null;
  rating_count: number;
  approved_at: Date | null;
  created_at: Date;
}

export async function toDriverDto(d: DriverRow) {
  return {
    userId: d.user_id,
    status: d.status,
    statusReason: d.status_reason,
    licenseNumber: d.license_number,
    vehicle: {
      make: d.vehicle_make,
      model: d.vehicle_model,
      color: d.vehicle_color,
      plate: d.vehicle_plate,
      year: d.vehicle_year,
      class: d.vehicle_class,
    },
    rating: d.rating_avg,
    ratingCount: d.rating_count,
    isOnline: await locations.isOnline(d.user_id),
    approvedAt: d.approved_at,
    createdAt: d.created_at,
  };
}

export function getDriver(userId: string) {
  return queryOne<DriverRow>('SELECT * FROM drivers WHERE user_id = $1', [userId]);
}

export async function requireApprovedDriver(userId: string) {
  const d = await getDriver(userId);
  if (!d) throw forbidden('You are not registered as a driver');
  if (d.status !== 'approved') throw forbidden(`Your driver account is ${d.status}`);
  return d;
}

export interface DriverApplication {
  licenseNumber: string;
  vehicleMake: string;
  vehicleModel: string;
  vehicleColor: string;
  vehiclePlate: string;
  vehicleYear?: number;
  vehicleClass: string;
}

/** Creates or updates a driver application. Editing an application sends it back for review. */
export async function apply(userId: string, a: DriverApplication) {
  const cfg = await getFareConfig(a.vehicleClass);
  if (!cfg || !cfg.is_active) throw badRequest('INVALID_VEHICLE_CLASS', 'Unknown vehicle class');
  const existing = await getDriver(userId);
  if (existing?.status === 'suspended') throw forbidden('Your driver account is suspended');
  if (existing && (await locations.getActiveRide(userId))) throw conflict('DRIVER_BUSY', 'Finish your current ride first');
  const plate = a.vehiclePlate.toUpperCase().replace(/\s+/g, ' ').trim();
  try {
    const row = await queryOne<DriverRow>(
      `INSERT INTO drivers (user_id, license_number, vehicle_make, vehicle_model, vehicle_color, vehicle_plate,
         vehicle_year, vehicle_class)
       VALUES ($1, $2, $3, $4, $5, $6, $7, $8)
       ON CONFLICT (user_id) DO UPDATE SET license_number = EXCLUDED.license_number,
         vehicle_make = EXCLUDED.vehicle_make, vehicle_model = EXCLUDED.vehicle_model,
         vehicle_color = EXCLUDED.vehicle_color, vehicle_plate = EXCLUDED.vehicle_plate,
         vehicle_year = EXCLUDED.vehicle_year, vehicle_class = EXCLUDED.vehicle_class,
         status = 'pending', status_reason = NULL, approved_at = NULL, updated_at = now()
       RETURNING *`,
      [userId, a.licenseNumber, a.vehicleMake, a.vehicleModel, a.vehicleColor, plate, a.vehicleYear ?? null, a.vehicleClass],
    );
    await locations.setOffline(userId);
    return row!;
  } catch (err) {
    if ((err as { constraint?: string }).constraint === 'drivers_vehicle_plate_key') {
      throw conflict('PLATE_TAKEN', 'This vehicle is already registered to another driver');
    }
    throw err;
  }
}

export async function goOnline(userId: string) {
  await requireApprovedDriver(userId);
  await locations.setOnline(userId);
}

export async function goOffline(userId: string) {
  await locations.setOffline(userId);
  // Hand any pending offer to the next driver straight away
  await query(
    `UPDATE ride_offers SET status = 'declined', responded_at = now() WHERE driver_id = $1 AND status = 'pending'`,
    [userId],
  );
}

export async function setStatus(userId: string, status: DriverRow['status'], reason?: string) {
  const row = await queryOne<DriverRow>(
    `UPDATE drivers SET status = $2::driver_status, status_reason = $3,
       approved_at = CASE WHEN $2::driver_status = 'approved' THEN now() ELSE approved_at END, updated_at = now()
     WHERE user_id = $1 RETURNING *`,
    [userId, status, reason ?? null],
  );
  if (!row) throw notFound('Driver');
  if (status !== 'approved') await goOffline(userId);
  return row;
}

export async function earnings(driverId: string, from: Date, to: Date) {
  const row = await queryOne<{ rides: number; gross: number; commission: number; cash_collected: number }>(
    `SELECT count(*) AS rides, coalesce(sum(amount), 0) AS gross, coalesce(sum(commission), 0) AS commission,
       coalesce(sum(amount) FILTER (WHERE method = 'cash'), 0) AS cash_collected
     FROM payments WHERE driver_id = $1 AND created_at >= $2 AND created_at < $3 AND status = 'paid'`,
    [driverId, from, to],
  );
  return {
    from,
    to,
    rides: row!.rides,
    gross: row!.gross,
    commission: row!.commission,
    net: row!.gross - row!.commission,
    cashCollected: row!.cash_collected,
  };
}

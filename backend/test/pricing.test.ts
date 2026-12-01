import { describe, expect, it } from 'vitest';
import { calculateFare, commissionFor, type FareConfig } from '../src/services/pricing.js';
import { estimateRouteHaversine } from '../src/services/routing.js';

const economy: FareConfig = {
  vehicle_class: 'economy',
  display_name: 'Economy',
  seats: 4,
  base_fare: 1000,
  per_km: 800,
  per_minute: 80,
  minimum_fare: 3000,
  booking_fee: 200,
  surge_multiplier: 1,
  sort_order: 1,
  is_active: true,
};

describe('fares', () => {
  it('charges base + distance + time + booking fee, rounded up to a whole unit', () => {
    // 10 km, 20 min: 1000 + 8000 + 1600 = 10600, + 200 fee = 10800
    expect(calculateFare(economy, 10_000, 1200)).toBe(10_800);
    // 10.05 km: 10640 + 200 = 10840 -> rounds up to 10900
    expect(calculateFare(economy, 10_050, 1200)).toBe(10_900);
  });

  it('applies the minimum fare to short trips', () => {
    expect(calculateFare(economy, 500, 60)).toBe(3_200); // 3000 minimum + 200 fee
  });

  it('applies surge to the trip part only, not the booking fee', () => {
    expect(calculateFare({ ...economy, surge_multiplier: 1.5 }, 10_000, 1200)).toBe(16_100); // 10600*1.5 + 200
  });

  it('computes commission', () => {
    expect(commissionFor(10_800, 15)).toBe(1_620);
  });

  it('estimates road distance and time without a routing service', () => {
    // Main Mall to Riverwalk: ~2.8 km straight line, ~3.75 km by road
    const r = estimateRouteHaversine({ lat: -24.6553, lng: 25.9087 }, { lat: -24.665, lng: 25.934 });
    expect(r.distanceM).toBeGreaterThan(3_500);
    expect(r.distanceM).toBeLessThan(4_000);
    expect(r.durationS).toBeGreaterThan(300);
  });
});

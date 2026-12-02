import { config } from '../config.js';
import { pushToUser } from './push.js';
import type { RideRow } from './rides.js';

/** Push messages for ride events. Each carries a ready-made title and body for the app to show. */

export function formatMoney(minor: number, currency: string) {
  const amount = (minor / 100).toLocaleString('en-US', { minimumFractionDigits: 2, maximumFractionDigits: 2 });
  return currency === 'BWP' ? `P${amount}` : `${currency} ${amount}`;
}

const distance = (m: number) => (m < 1000 ? `${Math.round(m / 10) * 10} m` : `${(m / 1000).toFixed(1)} km`);

const car = (r: RideRow) =>
  [[r.vehicle_color, r.vehicle_make, r.vehicle_model].filter(Boolean).join(' '), r.vehicle_plate].filter(Boolean).join(' · ');

export type RiderEvent = 'driver_assigned' | 'driver_arrived' | 'completed' | 'no_drivers' | 'rider_no_show' | 'driver_dropped';

export function riderMessage(r: RideRow, event: RiderEvent): { title: string; body: string } {
  const driver = r.driver_name ?? 'Your driver';
  switch (event) {
    case 'driver_assigned':
      return { title: `${driver} is on the way`, body: car(r) };
    case 'driver_arrived':
      return { title: 'Your driver is outside', body: `Look for the ${car(r)}` };
    case 'completed':
      return { title: "You've arrived", body: `Please pay ${formatMoney(r.fare, r.currency)} in cash. Rate your trip in the app.` };
    case 'no_drivers':
      return { title: 'No drivers available', body: 'All drivers near you are busy. Please try again in a few minutes.' };
    case 'rider_no_show':
      return { title: 'Ride cancelled', body: "Your driver waited at the pickup point but couldn't find you." };
    case 'driver_dropped':
      return { title: 'Finding you another driver', body: 'Your driver had to cancel. We are looking for someone else.' };
  }
}

export function notifyRider(r: RideRow, event: RiderEvent) {
  const { title, body } = riderMessage(r, event);
  pushToUser(r.rider_id, 'rider', {
    data: { type: 'ride_update', rideId: r.id, status: r.status, event, title, body },
    highPriority: true,
    ttlSeconds: 600,
    collapseKey: `ride-${r.id}`,
  });
}

export function notifyDriverRiderCancelled(driverId: string, rideId: string) {
  pushToUser(driverId, 'driver', {
    data: { type: 'ride_update', rideId, status: 'cancelled', event: 'rider_cancelled', title: 'Trip cancelled', body: 'The rider cancelled the trip.' },
    highPriority: true,
    ttlSeconds: 600,
    collapseKey: `ride-${rideId}`,
  });
}

export function notifyOffer(
  driverId: string,
  offer: { rideId: string; fare: number; currency: string; distanceToPickupM: number; pickup: { address: string | null } },
) {
  pushToUser(driverId, 'driver', {
    data: {
      type: 'ride_offer',
      rideId: offer.rideId,
      title: `New ride request · ${formatMoney(offer.fare, offer.currency)}`,
      body: `Pickup ${distance(offer.distanceToPickupM)} away${offer.pickup.address ? `: ${offer.pickup.address}` : ''}`,
      expiresInSeconds: String(config.OFFER_TIMEOUT_SECONDS),
    },
    highPriority: true,
    // Useless once the offer has expired
    ttlSeconds: config.OFFER_TIMEOUT_SECONDS,
    collapseKey: 'offer',
  });
}

export function notifyOfferRevoked(driverId: string, rideId: string) {
  pushToUser(driverId, 'driver', {
    data: { type: 'offer_revoked', rideId },
    highPriority: true,
    ttlSeconds: 60,
    collapseKey: 'offer',
  });
}

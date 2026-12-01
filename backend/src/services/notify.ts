import type { Server } from 'socket.io';

/**
 * Sends real-time events to users. Every connected socket joins the room `user:<id>`,
 * so an event reaches all of that user's devices. With the Redis adapter this also
 * works when the API runs on several servers.
 */
let io: Server | null = null;

export function setSocketServer(server: Server | null) {
  io = server;
}

export function emitToUser(userId: string, event: string, payload: unknown) {
  io?.to(`user:${userId}`).emit(event, payload);
}

export const Events = {
  RIDE_OFFER: 'ride:offer', // to driver: a new ride request
  RIDE_OFFER_REVOKED: 'ride:offer_revoked', // to driver: offer expired / ride cancelled / taken
  RIDE_UPDATED: 'ride:updated', // to rider and driver: ride status or details changed
  DRIVER_LOCATION: 'driver:location', // to rider: assigned driver's live position
} as const;

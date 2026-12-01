import type { FastifyRequest } from 'fastify';
import { forbidden, unauthorized } from '../lib/errors.js';
import { verifyAccessToken } from '../lib/tokens.js';
import { getUser, type User } from '../services/auth.js';
import { requireApprovedDriver } from '../services/drivers.js';

export async function authUser(req: FastifyRequest): Promise<User> {
  const header = req.headers.authorization;
  if (!header?.startsWith('Bearer ')) throw unauthorized();
  const userId = verifyAccessToken(header.slice(7));
  if (!userId) throw unauthorized('Invalid or expired token');
  const user = await getUser(userId);
  if (!user) throw unauthorized();
  if (user.is_blocked) throw forbidden('This account has been blocked');
  return user;
}

export async function authDriver(req: FastifyRequest) {
  const user = await authUser(req);
  const driver = await requireApprovedDriver(user.id);
  return { user, driver };
}

export async function authAdmin(req: FastifyRequest) {
  const user = await authUser(req);
  if (!user.is_admin) throw forbidden('Admins only');
  return user;
}

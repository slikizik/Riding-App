import type { FastifyInstance } from 'fastify';
import { z } from 'zod';
import { config } from '../config.js';
import { query } from '../db.js';
import { parse } from '../lib/validate.js';
import * as auth from '../services/auth.js';
import { registerToken, removeToken } from '../services/push.js';
import { authUser } from './guards.js';

export async function authRoutes(app: FastifyInstance) {
  app.post(
    '/v1/auth/otp/request',
    { config: { rateLimit: { max: config.OTP_REQUESTS_PER_10_MIN, timeWindow: '10 minutes' } } },
    async (req) => {
      const { phone } = parse(z.object({ phone: z.string().min(5).max(20) }), req.body);
      return auth.requestOtp(phone);
    },
  );

  app.post(
    '/v1/auth/otp/verify',
    { config: { rateLimit: { max: config.OTP_VERIFY_PER_10_MIN, timeWindow: '10 minutes' } } },
    async (req) => {
      const body = parse(z.object({ phone: z.string().min(5).max(20), code: z.string().regex(/^\d{6}$/) }), req.body);
      const { user, ...tokens } = await auth.verifyOtp(body.phone, body.code);
      return { user: auth.toUserDto(user), ...tokens };
    },
  );

  app.post('/v1/auth/refresh', async (req) => {
    const { refreshToken } = parse(z.object({ refreshToken: z.string().min(10) }), req.body);
    const { user, ...tokens } = await auth.refresh(refreshToken);
    return { user: auth.toUserDto(user), ...tokens };
  });

  app.post('/v1/auth/logout', async (req) => {
    const { refreshToken } = parse(z.object({ refreshToken: z.string().min(10) }), req.body);
    await auth.logout(refreshToken);
    return { ok: true };
  });

  app.get('/v1/me', async (req) => auth.toUserDto(await authUser(req)));

  // The app's Firebase token, so we can notify the phone when the app is closed
  app.post('/v1/me/push-token', async (req) => {
    const user = await authUser(req);
    const body = parse(z.object({ token: z.string().min(10).max(4096), app: z.enum(['rider', 'driver']) }), req.body);
    await registerToken(user.id, body.token, body.app);
    return { ok: true };
  });

  app.delete('/v1/me/push-token', async (req) => {
    const user = await authUser(req);
    const body = parse(z.object({ token: z.string().min(10).max(4096) }), req.body);
    await removeToken(user.id, body.token);
    return { ok: true };
  });

  app.patch('/v1/me', async (req) => {
    const user = await authUser(req);
    const { name } = parse(z.object({ name: z.string().trim().min(1).max(80) }), req.body);
    const [updated] = await query('UPDATE users SET name = $2, updated_at = now() WHERE id = $1 RETURNING *', [user.id, name]);
    return auth.toUserDto(updated);
  });
}

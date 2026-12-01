import crypto from 'node:crypto';
import { config } from '../config.js';
import { pool, query, queryOne, tx } from '../db.js';
import { AppError, badRequest, forbidden, unauthorized } from '../lib/errors.js';
import { normalizePhone } from '../lib/phone.js';
import { randomToken, sha256, signAccessToken } from '../lib/tokens.js';
import { sms } from './sms.js';

const RESEND_COOLDOWN_SECONDS = 30;

// Numbers that sign in with a fixed code and no SMS (testers, app store reviewers)
const testPhones = new Set(
  config.TEST_PHONES.split(',').map((p) => p.trim()).filter(Boolean).map((p) => normalizePhone(p)),
);
export const isTestPhone = (phone: string) => testPhones.has(phone);

const hashCode = (phone: string, code: string) =>
  crypto.createHmac('sha256', config.JWT_SECRET).update(`${phone}:${code}`).digest('hex');

export interface User {
  id: string;
  phone: string;
  name: string | null;
  is_admin: boolean;
  is_blocked: boolean;
  rating_avg: number | null;
  rating_count: number;
  created_at: Date;
}

export async function requestOtp(rawPhone: string) {
  const phone = normalizePhone(rawPhone);
  const existing = await queryOne<{ created_at: Date }>('SELECT created_at FROM otp_codes WHERE phone = $1', [phone]);
  if (existing && Date.now() - existing.created_at.getTime() < RESEND_COOLDOWN_SECONDS * 1000) {
    throw new AppError(429, 'OTP_COOLDOWN', `Please wait ${RESEND_COOLDOWN_SECONDS} seconds before requesting another code`);
  }
  const testNumber = isTestPhone(phone);
  const code = testNumber ? config.TEST_OTP_CODE! : crypto.randomInt(0, 1_000_000).toString().padStart(6, '0');
  await query(
    `INSERT INTO otp_codes (phone, code_hash, expires_at, attempts, created_at)
     VALUES ($1, $2, now() + make_interval(secs => $3), 0, now())
     ON CONFLICT (phone) DO UPDATE SET code_hash = EXCLUDED.code_hash, expires_at = EXCLUDED.expires_at,
       attempts = 0, created_at = now()`,
    [phone, hashCode(phone, code), config.OTP_TTL_SECONDS],
  );
  if (!testNumber) await sms.send(phone, `Your verification code is ${code}. It expires in ${Math.round(config.OTP_TTL_SECONDS / 60)} minutes.`);
  return { phone, expiresInSeconds: config.OTP_TTL_SECONDS };
}

export async function verifyOtp(rawPhone: string, code: string) {
  const phone = normalizePhone(rawPhone);
  const user = await tx(async (c) => {
    const otp = await queryOne<{ code_hash: string; expires_at: Date; attempts: number }>(
      'SELECT code_hash, expires_at, attempts FROM otp_codes WHERE phone = $1 FOR UPDATE',
      [phone],
      c,
    );
    if (!otp || otp.expires_at.getTime() < Date.now()) throw badRequest('OTP_INVALID', 'Code is invalid or has expired');
    if (otp.attempts >= config.OTP_MAX_ATTEMPTS) throw badRequest('OTP_TOO_MANY_ATTEMPTS', 'Too many attempts, request a new code');

    const expected = Buffer.from(otp.code_hash, 'hex');
    const actual = Buffer.from(hashCode(phone, code), 'hex');
    if (!crypto.timingSafeEqual(expected, actual)) {
      await c.query('UPDATE otp_codes SET attempts = attempts + 1 WHERE phone = $1', [phone]);
      return null; // commit the attempt counter, then report the error
    }
    await c.query('DELETE FROM otp_codes WHERE phone = $1', [phone]);
    return (await queryOne<User>(
      `INSERT INTO users (phone) VALUES ($1)
       ON CONFLICT (phone) DO UPDATE SET updated_at = now() RETURNING *`,
      [phone],
      c,
    ))!;
  });
  if (!user) throw badRequest('OTP_INVALID', 'Code is invalid or has expired');
  if (user.is_blocked) throw forbidden('This account has been blocked. Please contact support.');
  return { user, ...(await issueTokens(user.id)) };
}

async function issueTokens(userId: string) {
  const refreshToken = randomToken();
  await query(
    `INSERT INTO refresh_tokens (user_id, token_hash, expires_at)
     VALUES ($1, $2, now() + make_interval(days => $3))`,
    [userId, sha256(refreshToken), config.REFRESH_TOKEN_TTL_DAYS],
  );
  return {
    accessToken: signAccessToken(userId),
    accessTokenExpiresIn: config.ACCESS_TOKEN_TTL_SECONDS,
    refreshToken,
  };
}

/** Exchanges a refresh token for a new pair. Each refresh token works once (rotation). */
export async function refresh(refreshToken: string) {
  const row = await queryOne<{ id: string; user_id: string; revoked_at: Date | null; expires_at: Date }>(
    'SELECT id, user_id, revoked_at, expires_at FROM refresh_tokens WHERE token_hash = $1',
    [sha256(refreshToken)],
  );
  if (!row) throw unauthorized('Invalid refresh token');
  if (row.revoked_at) {
    // A used token came back: it may have been stolen, so sign the user out everywhere
    await query('UPDATE refresh_tokens SET revoked_at = now() WHERE user_id = $1 AND revoked_at IS NULL', [row.user_id]);
    throw unauthorized('Refresh token was already used');
  }
  if (row.expires_at.getTime() < Date.now()) throw unauthorized('Refresh token expired');
  const revoked = await pool.query('UPDATE refresh_tokens SET revoked_at = now() WHERE id = $1 AND revoked_at IS NULL', [row.id]);
  if (revoked.rowCount === 0) throw unauthorized('Refresh token was already used');
  const user = await getUser(row.user_id);
  if (!user || user.is_blocked) throw forbidden('Account unavailable');
  return { user, ...(await issueTokens(row.user_id)) };
}

export async function logout(refreshToken: string) {
  await query('UPDATE refresh_tokens SET revoked_at = now() WHERE token_hash = $1 AND revoked_at IS NULL', [sha256(refreshToken)]);
}

export function getUser(id: string) {
  return queryOne<User>('SELECT * FROM users WHERE id = $1', [id]);
}

export function toUserDto(u: User) {
  return {
    id: u.id,
    phone: u.phone,
    name: u.name,
    isAdmin: u.is_admin,
    rating: u.rating_avg,
    ratingCount: u.rating_count,
    createdAt: u.created_at,
  };
}

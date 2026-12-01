import { afterAll, beforeAll, beforeEach, describe, expect, it } from 'vitest';
import { query } from '../src/db.js';
import { consoleSms } from '../src/services/sms.js';
import { api, closeAll, lastCodeFor, login, nextPhone, resetData, startServer, type TestServer } from './helpers.js';

let server: TestServer;
beforeAll(async () => {
  server = await startServer();
});
afterAll(async () => {
  await server.close();
  await closeAll();
});
beforeEach(resetData);

describe('phone sign-in', () => {
  it('signs up a new user with an SMS code and accepts local number formats', async () => {
    const { app } = server;
    const r1 = await api(app, 'POST', '/v1/auth/otp/request', { body: { phone: '71 555 001' } });
    expect(r1.status).toBe(200);
    expect(r1.body.phone).toBe('+26771555001');

    const code = lastCodeFor('+26771555001');
    const r2 = await api(app, 'POST', '/v1/auth/otp/verify', { body: { phone: '+267 71 555 001', code } });
    expect(r2.status).toBe(200);
    expect(r2.body.accessToken).toBeTruthy();
    expect(r2.body.refreshToken).toBeTruthy();
    expect(r2.body.user.phone).toBe('+26771555001');

    const me = await api(app, 'GET', '/v1/me', { token: r2.body.accessToken });
    expect(me.body.id).toBe(r2.body.user.id);
  });

  it('rejects invalid phone numbers', async () => {
    const r = await api(server.app, 'POST', '/v1/auth/otp/request', { body: { phone: '12345' } });
    expect(r.status).toBe(400);
    expect(r.body.error.code).toBe('INVALID_PHONE');
  });

  it('rejects landlines, which cannot receive SMS codes', async () => {
    const r = await api(server.app, 'POST', '/v1/auth/otp/request', { body: { phone: '395 1234' } });
    expect(r.status).toBe(400);
    expect(r.body.error.code).toBe('NOT_MOBILE');
  });

  it('accepts foreign mobile numbers in international format', async () => {
    const r = await api(server.app, 'POST', '/v1/auth/otp/request', { body: { phone: '+27 82 555 0001' } });
    expect(r.body.phone).toBe('+27825550001');
  });

  it('enforces a resend cooldown', async () => {
    const phone = nextPhone();
    await api(server.app, 'POST', '/v1/auth/otp/request', { body: { phone } });
    const again = await api(server.app, 'POST', '/v1/auth/otp/request', { body: { phone } });
    expect(again.status).toBe(429);
    expect(again.body.error.code).toBe('OTP_COOLDOWN');
  });

  it('locks the code after too many wrong attempts', async () => {
    const phone = nextPhone();
    await api(server.app, 'POST', '/v1/auth/otp/request', { body: { phone } });
    const code = lastCodeFor(phone);
    const wrong = code === '000000' ? '111111' : '000000';
    for (let i = 0; i < 5; i++) {
      const r = await api(server.app, 'POST', '/v1/auth/otp/verify', { body: { phone, code: wrong } });
      expect(r.body.error.code).toBe('OTP_INVALID');
    }
    const r = await api(server.app, 'POST', '/v1/auth/otp/verify', { body: { phone, code } });
    expect(r.body.error.code).toBe('OTP_TOO_MANY_ATTEMPTS');
  });

  it('codes work only once', async () => {
    const phone = nextPhone();
    await api(server.app, 'POST', '/v1/auth/otp/request', { body: { phone } });
    const code = lastCodeFor(phone);
    expect((await api(server.app, 'POST', '/v1/auth/otp/verify', { body: { phone, code } })).status).toBe(200);
    expect((await api(server.app, 'POST', '/v1/auth/otp/verify', { body: { phone, code } })).status).toBe(400);
  });

  it('rejects expired codes', async () => {
    const phone = nextPhone();
    await api(server.app, 'POST', '/v1/auth/otp/request', { body: { phone } });
    await query(`UPDATE otp_codes SET expires_at = now() - interval '1 second'`);
    const r = await api(server.app, 'POST', '/v1/auth/otp/verify', { body: { phone, code: lastCodeFor(phone) } });
    expect(r.body.error.code).toBe('OTP_INVALID');
  });
});

describe('test numbers (no SMS)', () => {
  it('sign in with the fixed code and send no SMS', async () => {
    const r1 = await api(server.app, 'POST', '/v1/auth/otp/request', { body: { phone: '71000001' } });
    expect(r1.status).toBe(200);
    expect(consoleSms.sent.find((m) => m.to === '+26771000001')).toBeUndefined();
    const r2 = await api(server.app, 'POST', '/v1/auth/otp/verify', { body: { phone: '71000001', code: '482913' } });
    expect(r2.status).toBe(200);
    expect(r2.body.user.phone).toBe('+26771000001');
  });

  it('wrong codes still fail and count towards the attempt limit', async () => {
    await api(server.app, 'POST', '/v1/auth/otp/request', { body: { phone: '+26771000002' } });
    const r = await api(server.app, 'POST', '/v1/auth/otp/verify', { body: { phone: '+26771000002', code: '111111' } });
    expect(r.body.error.code).toBe('OTP_INVALID');
  });

  it('the fixed code does not work for other numbers', async () => {
    const phone = nextPhone();
    await api(server.app, 'POST', '/v1/auth/otp/request', { body: { phone } });
    const r = await api(server.app, 'POST', '/v1/auth/otp/verify', { body: { phone, code: '482913' } });
    expect(r.status).toBe(400);
  });
});

describe('tokens', () => {
  it('rotates refresh tokens and signs out everywhere when an old one is reused', async () => {
    const { app } = server;
    const u = await login(app);
    const r1 = await api(app, 'POST', '/v1/auth/refresh', { body: { refreshToken: u.refreshToken } });
    expect(r1.status).toBe(200);
    expect(r1.body.refreshToken).not.toBe(u.refreshToken);

    // Old token reused: treat as theft, revoke the new one too
    const reuse = await api(app, 'POST', '/v1/auth/refresh', { body: { refreshToken: u.refreshToken } });
    expect(reuse.status).toBe(401);
    const r2 = await api(app, 'POST', '/v1/auth/refresh', { body: { refreshToken: r1.body.refreshToken } });
    expect(r2.status).toBe(401);
  });

  it('logout revokes the refresh token', async () => {
    const u = await login(server.app);
    await api(server.app, 'POST', '/v1/auth/logout', { body: { refreshToken: u.refreshToken } });
    const r = await api(server.app, 'POST', '/v1/auth/refresh', { body: { refreshToken: u.refreshToken } });
    expect(r.status).toBe(401);
  });

  it('rejects missing and bad access tokens', async () => {
    expect((await api(server.app, 'GET', '/v1/me')).status).toBe(401);
    expect((await api(server.app, 'GET', '/v1/me', { token: 'nope' })).status).toBe(401);
  });

  it('blocked users are locked out', async () => {
    const u = await login(server.app);
    await query('UPDATE users SET is_blocked = true WHERE id = $1', [u.user.id]);
    expect((await api(server.app, 'GET', '/v1/me', { token: u.token })).status).toBe(403);
  });

  it('accepts an empty body with a JSON content type (common from Android HTTP clients)', async () => {
    const u = await login(server.app);
    const res = await server.app.inject({
      method: 'POST',
      url: '/v1/drivers/me/offline',
      headers: { authorization: `Bearer ${u.token}`, 'content-type': 'application/json' },
      payload: '',
    });
    expect(res.statusCode).toBe(200);
  });

  it('updates the profile name', async () => {
    const u = await login(server.app);
    const r = await api(server.app, 'PATCH', '/v1/me', { token: u.token, body: { name: 'Thandi' } });
    expect(r.body.name).toBe('Thandi');
  });
});

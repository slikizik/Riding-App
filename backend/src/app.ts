import cors from '@fastify/cors';
import rateLimit from '@fastify/rate-limit';
import Fastify from 'fastify';
import { config } from './config.js';
import { pool } from './db.js';
import { AppError } from './lib/errors.js';
import fs from 'node:fs';
import path from 'node:path';
import { CONTENT_TYPES, findProjectDir } from './lib/static.js';
import { redis } from './redis.js';
import { adminRoutes } from './routes/admin.js';
import { authRoutes } from './routes/auth.js';
import { driverRoutes } from './routes/drivers.js';
import { rideRoutes } from './routes/rides.js';

export async function buildApp() {
  const app = Fastify({
    logger: config.NODE_ENV === 'test' ? false : { level: config.LOG_LEVEL },
    trustProxy: true,
    bodyLimit: 64 * 1024,
  });

  // Mobile HTTP clients often send `Content-Type: application/json` with an empty body on
  // action endpoints (e.g. POST /v1/drivers/me/online); treat that as {} instead of an error
  app.removeContentTypeParser('application/json');
  app.addContentTypeParser('application/json', { parseAs: 'string' }, (_req, body, done) => {
    const text = (body as string).trim();
    if (!text) return done(null, {});
    try {
      done(null, JSON.parse(text));
    } catch {
      const err = new Error('Invalid JSON body') as Error & { statusCode: number };
      err.statusCode = 400;
      done(err, undefined);
    }
  });

  await app.register(cors, { origin: config.CORS_ORIGIN === '*' ? true : config.CORS_ORIGIN.split(',') });
  await app.register(rateLimit, {
    global: false,
    redis,
    // Automated tests sign in many users from one address
    allowList: () => config.NODE_ENV === 'test',
  });

  app.setErrorHandler((err, req, reply) => {
    if (err instanceof AppError) {
      return reply.code(err.statusCode).send({ error: { code: err.code, message: err.message, details: err.details } });
    }
    const e = err as { statusCode?: number; message?: string };
    if (e.statusCode === 429) {
      return reply.code(429).send({ error: { code: 'RATE_LIMITED', message: 'Too many requests, slow down' } });
    }
    if (e.statusCode && e.statusCode < 500) {
      return reply.code(e.statusCode).send({ error: { code: 'BAD_REQUEST', message: e.message } });
    }
    req.log.error(err);
    if (config.NODE_ENV === 'test') console.error(err);
    return reply.code(500).send({ error: { code: 'INTERNAL', message: 'Something went wrong' } });
  });

  app.setNotFoundHandler((_req, reply) => {
    reply.code(404).send({ error: { code: 'NOT_FOUND', message: 'Route not found' } });
  });

  app.get('/health', async () => {
    await pool.query('SELECT 1');
    await redis.ping();
    return { ok: true };
  });

  // Admin website (backend/admin): plain files, talks to the /v1/admin API from the same address
  const adminDir = findProjectDir('admin');
  if (adminDir) {
    app.get('/admin', (_req, reply) => reply.redirect('/admin/'));
    app.get('/', (_req, reply) => reply.redirect('/admin/'));
    app.get('/admin/*', async (req, reply) => {
      const rel = (req.params as { '*': string })['*'] || 'index.html';
      const file = path.normalize(path.join(adminDir, rel));
      const type = CONTENT_TYPES[path.extname(file)];
      if (!file.startsWith(adminDir + path.sep) || !type || !fs.existsSync(file)) {
        return reply.code(404).send({ error: { code: 'NOT_FOUND', message: 'Not found' } });
      }
      reply
        .header('Content-Type', type)
        .header('Cache-Control', 'no-cache')
        .header('X-Frame-Options', 'DENY')
        .header('Referrer-Policy', 'no-referrer')
        .header(
          'Content-Security-Policy',
          [
            "default-src 'self'",
            "script-src 'self' https://cdn.jsdelivr.net",
            "style-src 'self' 'unsafe-inline' https://cdn.jsdelivr.net",
            "img-src 'self' data: blob: https://tiles.openfreemap.org",
            "connect-src 'self' https://tiles.openfreemap.org",
            "worker-src blob:",
            "frame-ancestors 'none'",
          ].join('; '),
        );
      return reply.send(fs.readFileSync(file));
    });
  }

  await app.register(authRoutes);
  await app.register(rideRoutes);
  await app.register(driverRoutes);
  await app.register(adminRoutes);

  return app;
}

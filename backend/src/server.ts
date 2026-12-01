import { buildApp } from './app.js';
import { config } from './config.js';
import { pool } from './db.js';
import { redis } from './redis.js';
import { startDispatcher, stopDispatcher } from './services/dispatcher.js';
import { createSocketServer } from './services/realtime.js';

const app = await buildApp();
const sockets = createSocketServer(app.server);
await app.listen({ port: config.PORT, host: '0.0.0.0' });
startDispatcher();
app.log.info(`API listening on :${config.PORT}`);

let shuttingDown = false;
async function shutdown(signal: string) {
  if (shuttingDown) return;
  shuttingDown = true;
  app.log.info(`${signal} received, shutting down`);
  await stopDispatcher();
  await sockets.close();
  await app.close();
  await pool.end();
  redis.disconnect();
  process.exit(0);
}
process.on('SIGTERM', () => void shutdown('SIGTERM'));
process.on('SIGINT', () => void shutdown('SIGINT'));

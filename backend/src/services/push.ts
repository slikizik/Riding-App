import crypto from 'node:crypto';
import fs from 'node:fs';
import { config } from '../config.js';
import { query } from '../db.js';

/**
 * Push notifications through Firebase Cloud Messaging (HTTP v1 API). They reach phones when
 * the app is closed; while it's open, the live connection (Socket.IO) does the job and the
 * app ignores the push. Without FCM_SERVICE_ACCOUNT set, pushes are simply skipped.
 */

export type PushApp = 'rider' | 'driver';

export interface PushMessage {
  /** Delivered to the app as key/value strings; the app builds the notification */
  data: Record<string, string>;
  highPriority?: boolean;
  ttlSeconds?: number;
  /** A newer message with the same key replaces an undelivered older one */
  collapseKey?: string;
}

export type SendResult = 'ok' | 'invalid_token' | 'error';

export interface PushSender {
  send(token: string, msg: PushMessage): Promise<SendResult>;
}

interface ServiceAccount {
  project_id: string;
  client_email: string;
  private_key: string;
  token_uri: string;
}

/** Accepts the service account as JSON, base64-encoded JSON, or a path to the JSON file */
export function loadServiceAccount(value: string): ServiceAccount {
  const v = value.trim();
  const text = v.startsWith('{') ? v : fs.existsSync(v) ? fs.readFileSync(v, 'utf8') : Buffer.from(v, 'base64').toString('utf8');
  const sa = JSON.parse(text) as ServiceAccount;
  if (!sa.project_id || !sa.client_email || !sa.private_key) throw new Error('FCM_SERVICE_ACCOUNT is missing fields');
  sa.token_uri ||= 'https://oauth2.googleapis.com/token';
  return sa;
}

const b64url = (b: Buffer | string) => Buffer.from(b).toString('base64url');

export class FcmSender implements PushSender {
  private accessToken: { value: string; expiresAt: number } | null = null;

  constructor(
    private sa: ServiceAccount,
    private apiUrl = 'https://fcm.googleapis.com',
  ) {}

  /** OAuth access token from a self-signed JWT (Google's service-account flow), cached ~1 hour */
  private async token(): Promise<string> {
    if (this.accessToken && this.accessToken.expiresAt > Date.now() + 60_000) return this.accessToken.value;
    const now = Math.floor(Date.now() / 1000);
    const header = b64url(JSON.stringify({ alg: 'RS256', typ: 'JWT' }));
    const claims = b64url(
      JSON.stringify({
        iss: this.sa.client_email,
        scope: 'https://www.googleapis.com/auth/firebase.messaging',
        aud: this.sa.token_uri,
        iat: now,
        exp: now + 3600,
      }),
    );
    const signature = crypto.sign('RSA-SHA256', Buffer.from(`${header}.${claims}`), this.sa.private_key);
    const res = await fetch(this.sa.token_uri, {
      method: 'POST',
      headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
      body: new URLSearchParams({
        grant_type: 'urn:ietf:params:oauth:grant-type:jwt-bearer',
        assertion: `${header}.${claims}.${b64url(signature)}`,
      }),
      signal: AbortSignal.timeout(10_000),
    });
    if (!res.ok) throw new Error(`FCM auth failed: ${res.status} ${await res.text()}`);
    const body = (await res.json()) as { access_token: string; expires_in: number };
    this.accessToken = { value: body.access_token, expiresAt: Date.now() + body.expires_in * 1000 };
    return body.access_token;
  }

  async send(token: string, msg: PushMessage): Promise<SendResult> {
    try {
      const res = await fetch(`${this.apiUrl}/v1/projects/${this.sa.project_id}/messages:send`, {
        method: 'POST',
        headers: { Authorization: `Bearer ${await this.token()}`, 'Content-Type': 'application/json' },
        body: JSON.stringify({
          message: {
            token,
            data: msg.data,
            android: {
              priority: msg.highPriority ? 'HIGH' : 'NORMAL',
              ...(msg.ttlSeconds !== undefined ? { ttl: `${msg.ttlSeconds}s` } : {}),
              ...(msg.collapseKey ? { collapse_key: msg.collapseKey } : {}),
            },
          },
        }),
        signal: AbortSignal.timeout(10_000),
      });
      if (res.ok) return 'ok';
      const text = await res.text();
      // App uninstalled or token replaced: forget it
      if (res.status === 404 || text.includes('UNREGISTERED')) return 'invalid_token';
      console.warn(`[push] FCM ${res.status}: ${text.slice(0, 300)}`);
      return 'error';
    } catch (err) {
      console.warn('[push] send failed:', (err as Error).message);
      return 'error';
    }
  }
}

function senderFromConfig(): PushSender | null {
  if (!config.FCM_SERVICE_ACCOUNT) return null;
  try {
    return new FcmSender(loadServiceAccount(config.FCM_SERVICE_ACCOUNT), config.FCM_API_URL);
  } catch (err) {
    console.error('[push] FCM_SERVICE_ACCOUNT is invalid, push notifications are off:', (err as Error).message);
    return null;
  }
}

let sender: PushSender | null = senderFromConfig();
const pending = new Set<Promise<void>>();

/** Tests swap in a recording sender */
export function setPushSender(s: PushSender | null) {
  sender = s;
}

/** Waits for pushes still being sent (tests) */
export async function flushPush() {
  await Promise.all([...pending]);
}

export async function registerToken(userId: string, token: string, app: PushApp) {
  // A phone's token follows whoever signs in on it
  await query(
    `INSERT INTO push_tokens (token, user_id, app) VALUES ($1, $2, $3)
     ON CONFLICT (token) DO UPDATE SET user_id = EXCLUDED.user_id, app = EXCLUDED.app, updated_at = now()`,
    [token, userId, app],
  );
}

export async function removeToken(userId: string, token: string) {
  await query('DELETE FROM push_tokens WHERE token = $1 AND user_id = $2', [token, userId]);
}

/** Sends to all of a user's phones for one app. Returns immediately; never throws. */
export function pushToUser(userId: string, app: PushApp, msg: PushMessage) {
  const s = sender;
  if (!s) return;
  const job = (async () => {
    const tokens = await query<{ token: string }>('SELECT token FROM push_tokens WHERE user_id = $1 AND app = $2', [userId, app]);
    await Promise.all(
      tokens.map(async ({ token }) => {
        if ((await s.send(token, msg)) === 'invalid_token') {
          await query('DELETE FROM push_tokens WHERE token = $1', [token]);
        }
      }),
    );
  })()
    .catch((err) => console.warn('[push] failed:', (err as Error).message))
    .finally(() => pending.delete(job));
  pending.add(job);
}

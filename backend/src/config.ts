import 'dotenv/config';
import { z } from 'zod';

const int = (def: number) => z.coerce.number().int().default(def);

const schema = z.object({
  NODE_ENV: z.enum(['development', 'test', 'production']).default('development'),
  PORT: int(3000),
  LOG_LEVEL: z.string().default('info'),
  CORS_ORIGIN: z.string().default('*'),

  DATABASE_URL: z.string().default('postgres://ride:ride@localhost:5432/ride'),
  REDIS_URL: z.string().default('redis://localhost:6379'),

  JWT_SECRET: z.string().min(16).default('dev-secret-change-me-please'),
  ACCESS_TOKEN_TTL_SECONDS: int(3600),
  REFRESH_TOKEN_TTL_DAYS: int(60),
  OTP_TTL_SECONDS: int(300),
  OTP_MAX_ATTEMPTS: int(5),
  // Code requests allowed per IP address per 10 minutes
  OTP_REQUESTS_PER_10_MIN: int(5),
  // Code checks allowed per IP address per 10 minutes
  OTP_VERIFY_PER_10_MIN: int(20),
  // Testing without SMS: these numbers (comma-separated, any format) sign in with TEST_OTP_CODE
  TEST_PHONES: z.string().default(''),
  TEST_OTP_CODE: z.string().regex(/^\d{6}$/).optional(),

  DEFAULT_COUNTRY: z.string().length(2).default('BW'),
  CURRENCY: z.string().length(3).default('BWP'),
  COMMISSION_PERCENT: z.coerce.number().min(0).max(100).default(15),

  SMS_PROVIDER: z.enum(['console', 'twilio', 'africastalking']).default('console'),
  TWILIO_ACCOUNT_SID: z.string().optional(),
  TWILIO_AUTH_TOKEN: z.string().optional(),
  TWILIO_FROM: z.string().optional(),
  AFRICASTALKING_USERNAME: z.string().optional(),
  AFRICASTALKING_API_KEY: z.string().optional(),
  AFRICASTALKING_SENDER_ID: z.string().optional(),

  ROUTING_PROVIDER: z.enum(['haversine', 'osrm', 'google']).default('haversine'),
  OSRM_URL: z.string().optional(),
  GOOGLE_MAPS_API_KEY: z.string().optional(),

  // Push notifications (Firebase Cloud Messaging). Service account key as JSON, base64 or a file path.
  FCM_SERVICE_ACCOUNT: z.string().optional(),
  FCM_API_URL: z.string().default('https://fcm.googleapis.com'),

  DISPATCH_TICK_MS: int(1000),
  DISPATCH_RADIUS_M: int(5000),
  OFFER_TIMEOUT_SECONDS: int(15),
  SEARCH_TIMEOUT_SECONDS: int(180),
  DRIVER_LOCATION_STALE_SECONDS: int(60),
});

// Empty strings in .env mean "not set"
const raw = Object.fromEntries(Object.entries(process.env).filter(([, v]) => v !== ''));
const parsed = schema.safeParse(raw);
if (!parsed.success) {
  console.error('Invalid configuration:', parsed.error.issues);
  process.exit(1);
}

export const config = parsed.data;

if (config.TEST_PHONES && !config.TEST_OTP_CODE) {
  throw new Error('TEST_PHONES is set, so TEST_OTP_CODE (6 digits) must be set too');
}

if (config.NODE_ENV === 'production') {
  if (config.JWT_SECRET === 'dev-secret-change-me-please' || config.JWT_SECRET.startsWith('change-me')) {
    throw new Error('JWT_SECRET must be set to a strong random value in production');
  }
  if (config.SMS_PROVIDER === 'console' && !config.TEST_PHONES) {
    throw new Error('SMS_PROVIDER=console cannot be used in production (codes would only be logged)');
  }
  if (config.TEST_PHONES && config.TEST_OTP_CODE === '000000') {
    throw new Error('Choose a less guessable TEST_OTP_CODE');
  }
}

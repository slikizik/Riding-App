import { defineConfig } from 'vitest/config';

export default defineConfig({
  test: {
    // Tests share one database, so run files one at a time
    fileParallelism: false,
    testTimeout: 20_000,
    hookTimeout: 30_000,
    globalSetup: './test/global-setup.ts',
    env: {
      NODE_ENV: 'test',
      DATABASE_URL: process.env.TEST_DATABASE_URL ?? 'postgres://ride:ride@localhost:5432/ride_test',
      REDIS_URL: process.env.TEST_REDIS_URL ?? 'redis://localhost:6379/1',
      SMS_PROVIDER: 'console',
      TEST_PHONES: '71 000 001, +26771000002',
      TEST_OTP_CODE: '482913',
      ROUTING_PROVIDER: 'haversine',
      DEFAULT_COUNTRY: 'BW',
      CURRENCY: 'BWP',
      TZ: 'Africa/Gaborone',
      COMMISSION_PERCENT: '15',
      OFFER_TIMEOUT_SECONDS: '15',
      SEARCH_TIMEOUT_SECONDS: '180',
    },
  },
});

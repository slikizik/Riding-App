// Runs once before all tests: bring the test database schema up to date
export default async function setup() {
  process.env.NODE_ENV = 'test';
  process.env.DATABASE_URL = process.env.TEST_DATABASE_URL ?? 'postgres://ride:ride@localhost:5432/ride_test';
  const { migrate } = await import('../src/migrate.js');
  const { pool } = await import('../src/db.js');
  await migrate(() => {});
  await pool.end();
}

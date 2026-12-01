/**
 * Makes a phone number an admin (creating the user if needed).
 *   npm run create-admin -- +27821234567 "Ops Team"
 * The admin then signs in with an SMS code like any other user.
 */
import { pool, queryOne } from '../src/db.js';
import { normalizePhone } from '../src/lib/phone.js';

const [rawPhone, name] = process.argv.slice(2);
if (!rawPhone) {
  console.error('Usage: npm run create-admin -- <phone> [name]');
  process.exit(1);
}

const phone = normalizePhone(rawPhone);
const user = await queryOne<{ id: string }>(
  `INSERT INTO users (phone, name, is_admin) VALUES ($1, $2, true)
   ON CONFLICT (phone) DO UPDATE SET is_admin = true, name = COALESCE(EXCLUDED.name, users.name), updated_at = now()
   RETURNING id`,
  [phone, name ?? null],
);
console.log(`Admin ready: ${phone} (user ${user!.id})`);
await pool.end();

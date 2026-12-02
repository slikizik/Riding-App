/**
 * Approves a driver by phone number (until the admin page exists).
 *   npm run approve-driver -- 72345678
 */
import { pool, queryOne } from '../src/db.js';
import { normalizePhone as parsePhone } from '../src/lib/phone.js';

// Plain message instead of a stack trace for a mistyped number
function normalizePhone(raw: string) {
  try {
    return parsePhone(raw);
  } catch {
    console.error(`"${raw}" isn't a valid mobile number`);
    process.exit(1);
  }
}

const raw = process.argv[2];
if (!raw) {
  console.error('Usage: npm run approve-driver -- <phone>');
  process.exit(1);
}
const phone = normalizePhone(raw);
const row = await queryOne<{ user_id: string }>(
  `UPDATE drivers SET status = 'approved', status_reason = NULL, approved_at = now(), updated_at = now()
   FROM users WHERE users.id = drivers.user_id AND users.phone = $1
   RETURNING drivers.user_id`,
  [phone],
);
console.log(row ? `Approved driver ${phone}` : `No driver application found for ${phone}. Submit it in the driver app first.`);
await pool.end();

/**
 * Makes a phone number an admin (creating the user if needed).
 *   npm run create-admin -- 71234567 "Ops Team"
 * The admin then signs in with an SMS code like any other user.
 * Remove admin rights:  npm run create-admin -- --remove 71234567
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

const args = process.argv.slice(2);
const remove = args[0] === '--remove';
const [rawPhone, name] = remove ? args.slice(1) : args;
if (!rawPhone) {
  console.error('Usage: npm run create-admin -- <phone> [name]    (or --remove <phone>)');
  process.exit(1);
}

if (remove) {
  const res = await queryOne<{ id: string }>(
    'UPDATE users SET is_admin = false, updated_at = now() WHERE phone = $1 RETURNING id',
    [normalizePhone(rawPhone)],
  );
  console.log(res ? `No longer an admin: ${normalizePhone(rawPhone)}` : 'No user with that number');
  await pool.end();
  process.exit(0);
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

import { parsePhoneNumberFromString, type CountryCode } from 'libphonenumber-js';
import { config } from '../config.js';
import { badRequest } from './errors.js';

/** Normalizes a phone number to E.164 (+27821234567). Local numbers use DEFAULT_COUNTRY. */
export function normalizePhone(input: string): string {
  const parsed = parsePhoneNumberFromString(input, config.DEFAULT_COUNTRY as CountryCode);
  if (!parsed || !parsed.isValid()) throw badRequest('INVALID_PHONE', 'Invalid phone number');
  return parsed.number;
}

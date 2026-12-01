import { parsePhoneNumberFromString, type CountryCode } from 'libphonenumber-js/max';
import { config } from '../config.js';
import { badRequest } from './errors.js';

/**
 * Normalizes a mobile number to E.164 (+26771234567). Local numbers use DEFAULT_COUNTRY;
 * foreign numbers work in international format. Landlines are rejected: they can't receive SMS.
 */
export function normalizePhone(input: string): string {
  const parsed = parsePhoneNumberFromString(input, config.DEFAULT_COUNTRY as CountryCode);
  if (!parsed || !parsed.isValid()) throw badRequest('INVALID_PHONE', 'Invalid phone number');
  const type = parsed.getType();
  if (type && type !== 'MOBILE' && type !== 'FIXED_LINE_OR_MOBILE') {
    throw badRequest('NOT_MOBILE', 'Please use a mobile number that can receive SMS');
  }
  return parsed.number;
}

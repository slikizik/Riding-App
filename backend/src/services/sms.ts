import { config } from '../config.js';

export interface SmsProvider {
  send(to: string, message: string): Promise<void>;
}

/** Development/test only: logs messages and keeps the latest ones in memory */
class ConsoleSms implements SmsProvider {
  readonly sent: { to: string; message: string }[] = [];
  async send(to: string, message: string) {
    this.sent.push({ to, message });
    if (this.sent.length > 100) this.sent.shift();
    if (config.NODE_ENV !== 'test') console.log(`[sms] to=${to} message="${message}"`);
  }
}

class TwilioSms implements SmsProvider {
  async send(to: string, message: string) {
    const { TWILIO_ACCOUNT_SID: sid, TWILIO_AUTH_TOKEN: token, TWILIO_FROM: from } = config;
    if (!sid || !token || !from) throw new Error('Twilio is not configured');
    const res = await fetch(`https://api.twilio.com/2010-04-01/Accounts/${sid}/Messages.json`, {
      method: 'POST',
      headers: {
        Authorization: 'Basic ' + Buffer.from(`${sid}:${token}`).toString('base64'),
        'Content-Type': 'application/x-www-form-urlencoded',
      },
      body: new URLSearchParams({ To: to, From: from, Body: message }),
    });
    if (!res.ok) throw new Error(`Twilio send failed: ${res.status} ${await res.text()}`);
  }
}

class AfricasTalkingSms implements SmsProvider {
  async send(to: string, message: string) {
    const { AFRICASTALKING_USERNAME: username, AFRICASTALKING_API_KEY: apiKey } = config;
    if (!username || !apiKey) throw new Error("Africa's Talking is not configured");
    const host = username === 'sandbox' ? 'api.sandbox.africastalking.com' : 'api.africastalking.com';
    const body = new URLSearchParams({ username, to, message });
    if (config.AFRICASTALKING_SENDER_ID) body.set('from', config.AFRICASTALKING_SENDER_ID);
    const res = await fetch(`https://${host}/version1/messaging`, {
      method: 'POST',
      headers: { apiKey, Accept: 'application/json', 'Content-Type': 'application/x-www-form-urlencoded' },
      body,
    });
    if (!res.ok) throw new Error(`Africa's Talking send failed: ${res.status} ${await res.text()}`);
  }
}

export const consoleSms = new ConsoleSms();

export const sms: SmsProvider =
  config.SMS_PROVIDER === 'twilio'
    ? new TwilioSms()
    : config.SMS_PROVIDER === 'africastalking'
      ? new AfricasTalkingSms()
      : consoleSms;

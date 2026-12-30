const PIN_STORAGE_KEY = 'daglog_pin_lock_v2';

export const CODE1_LENGTH = 6;
export const CODE2_LENGTH = 8;

interface StoredDualPinRecord {
  salt1: string;
  hash1: string;
  salt2: string;
  hash2: string;
  autoLockOnHide: boolean;
}

function randomSalt(): string {
  const bytes = new Uint8Array(16);
  crypto.getRandomValues(bytes);
  return Array.from(bytes, (b) => b.toString(16).padStart(2, '0')).join('');
}

async function hashPin(pin: string, salt: string, slot: '1' | '2'): Promise<string> {
  const data = new TextEncoder().encode(`${salt}:${slot}:${pin}:daglog`);
  const digest = await crypto.subtle.digest('SHA-256', data);
  return Array.from(new Uint8Array(digest), (b) => b.toString(16).padStart(2, '0')).join('');
}

function readRecord(): StoredDualPinRecord | null {
  try {
    const raw = localStorage.getItem(PIN_STORAGE_KEY);
    if (!raw) return null;
    const parsed = JSON.parse(raw) as Partial<StoredDualPinRecord>;
    if (!parsed.salt1 || !parsed.hash1 || !parsed.salt2 || !parsed.hash2) return null;
    return {
      salt1: parsed.salt1,
      hash1: parsed.hash1,
      salt2: parsed.salt2,
      hash2: parsed.hash2,
      autoLockOnHide: parsed.autoLockOnHide ?? true,
    };
  } catch {
    return null;
  }
}

export function hasPinConfigured(): boolean {
  return readRecord() !== null;
}

export function getAutoLockOnHide(): boolean {
  return readRecord()?.autoLockOnHide ?? true;
}

export function setAutoLockOnHide(enabled: boolean): void {
  const existing = readRecord();
  if (!existing) return;
  localStorage.setItem(
    PIN_STORAGE_KEY,
    JSON.stringify({ ...existing, autoLockOnHide: enabled })
  );
}

export async function savePins(
  code1: string,
  code2: string,
  autoLockOnHide = true
): Promise<void> {
  const salt1 = randomSalt();
  const salt2 = randomSalt();
  const hash1 = await hashPin(code1, salt1, '1');
  const hash2 = await hashPin(code2, salt2, '2');
  const record: StoredDualPinRecord = { salt1, hash1, salt2, hash2, autoLockOnHide };
  localStorage.setItem(PIN_STORAGE_KEY, JSON.stringify(record));
}

export async function verifyCode1(code1: string): Promise<boolean> {
  const record = readRecord();
  if (!record) return false;
  return (await hashPin(code1, record.salt1, '1')) === record.hash1;
}

export async function verifyCode2(code2: string): Promise<boolean> {
  const record = readRecord();
  if (!record) return false;
  return (await hashPin(code2, record.salt2, '2')) === record.hash2;
}

const BIOMETRIC_STORAGE_KEY = 'daglog_biometric_v1';

interface StoredBiometricRecord {
  credentialId: string;
}

function bytesToBase64Url(bytes: Uint8Array): string {
  let binary = '';
  for (let i = 0; i < bytes.length; i++) binary += String.fromCharCode(bytes[i]);
  return btoa(binary).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
}

function base64UrlToBytes(b64: string): Uint8Array<ArrayBuffer> {
  const padded = b64.replace(/-/g, '+').replace(/_/g, '/').padEnd(Math.ceil(b64.length / 4) * 4, '=');
  const binary = atob(padded);
  const buffer = new ArrayBuffer(binary.length);
  const out = new Uint8Array(buffer);
  for (let i = 0; i < binary.length; i++) out[i] = binary.charCodeAt(i);
  return out;
}

export async function isBiometricSupported(): Promise<boolean> {
  try {
    if (
      typeof window === 'undefined' ||
      !('PublicKeyCredential' in window) ||
      typeof window.PublicKeyCredential.isUserVerifyingPlatformAuthenticatorAvailable !== 'function'
    ) {
      return false;
    }
    return await window.PublicKeyCredential.isUserVerifyingPlatformAuthenticatorAvailable();
  } catch {
    return false;
  }
}

export function isBiometricEnabled(): boolean {
  try {
    const raw = localStorage.getItem(BIOMETRIC_STORAGE_KEY);
    if (!raw) return false;
    const parsed = JSON.parse(raw) as Partial<StoredBiometricRecord>;
    return Boolean(parsed.credentialId);
  } catch {
    return false;
  }
}

export async function registerBiometricUnlock(): Promise<{ ok: boolean; error?: string }> {
  if (!(await isBiometricSupported())) {
    return { ok: false, error: 'Dit apparaat ondersteunt geen vingerafdruk in de browser.' };
  }
  try {
    const challenge = crypto.getRandomValues(new Uint8Array(32));
    const userId = crypto.getRandomValues(new Uint8Array(16));
    const credential = (await navigator.credentials.create({
      publicKey: {
        challenge,
        rp: { name: 'Mike Drop' },
        user: {
          id: userId,
          name: 'mikedrop-gebruiker',
          displayName: 'Mike Drop',
        },
        pubKeyCredParams: [
          { type: 'public-key', alg: -7 },
          { type: 'public-key', alg: -257 },
        ],
        authenticatorSelection: {
          authenticatorAttachment: 'platform',
          userVerification: 'required',
          residentKey: 'preferred',
        },
        timeout: 60000,
      },
    })) as PublicKeyCredential | null;

    if (!credential) {
      return { ok: false, error: 'Vingerafdruk instellen geannuleerd.' };
    }
    const record: StoredBiometricRecord = {
      credentialId: bytesToBase64Url(new Uint8Array(credential.rawId)),
    };
    localStorage.setItem(BIOMETRIC_STORAGE_KEY, JSON.stringify(record));
    return { ok: true };
  } catch {
    return { ok: false, error: 'Kon vingerafdruk niet activeren. Gebruik beide pincodes.' };
  }
}

export async function authenticateBiometricUnlock(): Promise<{ ok: boolean; error?: string }> {
  try {
    const raw = localStorage.getItem(BIOMETRIC_STORAGE_KEY);
    if (!raw) return { ok: false, error: 'Vingerafdruk is niet ingesteld.' };
    const parsed = JSON.parse(raw) as StoredBiometricRecord;
    const challenge = crypto.getRandomValues(new Uint8Array(32));
    const assertion = await navigator.credentials.get({
      publicKey: {
        challenge,
        allowCredentials: [
          {
            type: 'public-key',
            id: base64UrlToBytes(parsed.credentialId),
          },
        ],
        userVerification: 'required',
        timeout: 60000,
      },
    });
    return assertion ? { ok: true } : { ok: false, error: 'Vingerafdruk niet herkend.' };
  } catch {
    return { ok: false, error: 'Vingerafdruk geannuleerd of niet beschikbaar.' };
  }
}

export function clearBiometricUnlock(): void {
  localStorage.removeItem(BIOMETRIC_STORAGE_KEY);
}

export function clearPin(): void {
  localStorage.removeItem(PIN_STORAGE_KEY);
  localStorage.removeItem('daglog_pin_lock_v1');
  clearBiometricUnlock();
}

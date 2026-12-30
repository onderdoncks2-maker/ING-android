const PIN_STORAGE_KEY_V3 = 'daglog_pin_lock_v3';
const PIN_STORAGE_KEY_V2 = 'daglog_pin_lock_v2';

export const PIN_LENGTH = 6;
export const DECOY_PIN = '123456';

interface StoredPinRecord {
  salt: string;
  hash: string;
  autoLockOnHide: boolean;
}

function randomSalt(): string {
  const bytes = new Uint8Array(16);
  crypto.getRandomValues(bytes);
  return Array.from(bytes, (b) => b.toString(16).padStart(2, '0')).join('');
}

async function hashPin(pin: string, salt: string): Promise<string> {
  const data = new TextEncoder().encode(`${salt}:${pin}:daglog_v3`);
  const digest = await crypto.subtle.digest('SHA-256', data);
  return Array.from(new Uint8Array(digest), (b) => b.toString(16).padStart(2, '0')).join('');
}

async function hashLegacyPin(pin: string, salt: string): Promise<string> {
  const data = new TextEncoder().encode(`${salt}:1:${pin}:daglog`);
  const digest = await crypto.subtle.digest('SHA-256', data);
  return Array.from(new Uint8Array(digest), (b) => b.toString(16).padStart(2, '0')).join('');
}

function readRecord(): { record: StoredPinRecord; isLegacy: boolean } | null {
  try {
    const rawV3 = localStorage.getItem(PIN_STORAGE_KEY_V3);
    if (rawV3) {
      const parsed = JSON.parse(rawV3) as Partial<StoredPinRecord>;
      if (parsed.salt && parsed.hash) {
        return {
          record: {
            salt: parsed.salt,
            hash: parsed.hash,
            autoLockOnHide: parsed.autoLockOnHide ?? true,
          },
          isLegacy: false,
        };
      }
    }

    const rawV2 = localStorage.getItem(PIN_STORAGE_KEY_V2);
    if (rawV2) {
      const parsedV2 = JSON.parse(rawV2) as { salt1?: string; hash1?: string; autoLockOnHide?: boolean };
      if (parsedV2.salt1 && parsedV2.hash1) {
        return {
          record: {
            salt: parsedV2.salt1,
            hash: parsedV2.hash1,
            autoLockOnHide: parsedV2.autoLockOnHide ?? true,
          },
          isLegacy: true,
        };
      }
    }

    return null;
  } catch {
    return null;
  }
}

export function hasPinConfigured(): boolean {
  return readRecord() !== null;
}

export function getAutoLockOnHide(): boolean {
  return readRecord()?.record.autoLockOnHide ?? true;
}

export function setAutoLockOnHide(enabled: boolean): void {
  const existing = readRecord();
  if (!existing) return;
  const updated: StoredPinRecord = { ...existing.record, autoLockOnHide: enabled };
  localStorage.setItem(PIN_STORAGE_KEY_V3, JSON.stringify(updated));
}

export async function savePin(code: string, autoLockOnHide = true): Promise<void> {
  const salt = randomSalt();
  const hash = await hashPin(code, salt);
  const record: StoredPinRecord = { salt, hash, autoLockOnHide };
  localStorage.setItem(PIN_STORAGE_KEY_V3, JSON.stringify(record));
  localStorage.removeItem(PIN_STORAGE_KEY_V2);
}

// Keep backward-compatible signature for any leftover callers
export async function savePins(
  code1: string,
  _code2?: string,
  autoLockOnHide = true
): Promise<void> {
  return savePin(code1, autoLockOnHide);
}

export function isDecoyPin(code: string): boolean {
  return code === DECOY_PIN;
}

export async function verifyPin(code: string): Promise<boolean> {
  const result = readRecord();
  if (!result) return false;
  const { record, isLegacy } = result;
  if (isLegacy) {
    const matchesLegacy = (await hashLegacyPin(code, record.salt)) === record.hash;
    if (matchesLegacy) {
      // Migrate seamlessly to v3
      await savePin(code, record.autoLockOnHide);
      return true;
    }
    return false;
  }
  return (await hashPin(code, record.salt)) === record.hash;
}

// Keep backward-compatible alias
export async function verifyCode1(code: string): Promise<boolean> {
  return verifyPin(code);
}

export async function verifyCode2(_code: string): Promise<boolean> {
  return true;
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
    return { ok: false, error: 'Kon vingerafdruk niet activeren. Gebruik je pincode.' };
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
  localStorage.removeItem(PIN_STORAGE_KEY_V3);
  localStorage.removeItem(PIN_STORAGE_KEY_V2);
  localStorage.removeItem('daglog_pin_lock_v1');
  clearBiometricUnlock();
}

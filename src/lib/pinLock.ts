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

export function clearPin(): void {
  localStorage.removeItem(PIN_STORAGE_KEY);
  localStorage.removeItem('daglog_pin_lock_v1');
}

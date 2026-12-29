const PIN_STORAGE_KEY = 'daglog_pin_lock_v1';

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
  const data = new TextEncoder().encode(`${salt}:${pin}:daglog`);
  const digest = await crypto.subtle.digest('SHA-256', data);
  return Array.from(new Uint8Array(digest), (b) => b.toString(16).padStart(2, '0')).join('');
}

function readRecord(): StoredPinRecord | null {
  try {
    const raw = localStorage.getItem(PIN_STORAGE_KEY);
    if (!raw) return null;
    const parsed = JSON.parse(raw) as Partial<StoredPinRecord>;
    if (!parsed.salt || !parsed.hash) return null;
    return {
      salt: parsed.salt,
      hash: parsed.hash,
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

export async function savePin(pin: string, autoLockOnHide = true): Promise<void> {
  const salt = randomSalt();
  const hash = await hashPin(pin, salt);
  const record: StoredPinRecord = { salt, hash, autoLockOnHide };
  localStorage.setItem(PIN_STORAGE_KEY, JSON.stringify(record));
}

export async function verifyPin(pin: string): Promise<boolean> {
  const record = readRecord();
  if (!record) return false;
  const candidate = await hashPin(pin, record.salt);
  return candidate === record.hash;
}

export function clearPin(): void {
  localStorage.removeItem(PIN_STORAGE_KEY);
}

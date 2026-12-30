import express from 'express';
import dotenv from 'dotenv';
import path from 'path';
import fs from 'fs';
import os from 'os';
import { GoogleGenAI } from '@google/genai';

dotenv.config();

const PORT = Number(process.env.PORT) || 3000;
const app = express();

app.use(express.json({ limit: '45mb' }));

// Shared Gemini client for multimodal audio transcription, diarization, and daily summaries
const ai = new GoogleGenAI({
  apiKey: process.env.GEMINI_API_KEY,
  httpOptions: { headers: { 'User-Agent': 'aistudio-build' } },
});

// Dedicated v1beta client for gemini-3.5-transcribe audio fallback
const audioAi = new GoogleGenAI({
  apiKey: process.env.GEMINI_API_KEY,
  apiVersion: 'v1beta',
  httpOptions: { headers: { 'User-Agent': 'aistudio-build' } },
});

interface KnownSpeakerInput {
  id: string;
  name: string;
  voiceProfile?: string;
}

interface DiarizedSegmentOutput {
  speakerId: string;
  speakerLabel: string;
  voiceProfile: string;
  startOffsetSec: number;
  endOffsetSec: number;
  text: string;
}

interface SpeakerUpdateOutput {
  speakerId: string;
  speakerLabel?: string;
  partnerName?: string;
  children?: string[];
  address?: string;
  hobbies?: string[];
  notes?: string;
}

interface DiarizationResult {
  isSpeechDetected: boolean;
  language: string;
  topic: string;
  segments: DiarizedSegmentOutput[];
  speakerUpdates?: SpeakerUpdateOutput[];
}

function normalizeMimeType(raw?: string): string {
  if (!raw) return 'audio/webm';
  const base = raw.split(';')[0].trim().toLowerCase();
  const allowed: Record<string, string> = {
    'audio/webm': 'audio/webm',
    'audio/ogg': 'audio/ogg',
    'audio/mp4': 'audio/mp4',
    'audio/m4a': 'audio/mp4',
    'audio/x-m4a': 'audio/mp4',
    'audio/mpeg': 'audio/mp3',
    'audio/mp3': 'audio/mp3',
    'audio/wav': 'audio/wav',
    'audio/x-wav': 'audio/wav',
    'audio/aac': 'audio/aac',
    'audio/flac': 'audio/flac',
    'video/webm': 'audio/webm',
  };
  return allowed[base] ?? 'audio/webm';
}

function hasGeminiKey(): boolean {
  return Boolean((process.env.GEMINI_API_KEY || '').trim());
}

function hasDeepgramKey(): boolean {
  return Boolean((process.env.DEEPGRAM_API_KEY || '').trim());
}

function hasGroqKey(): boolean {
  return Boolean((process.env.GROQ_API_KEY || '').trim());
}

type ProviderKey = 'gemini' | 'deepgram' | 'groq';

interface ProviderQuotaEntry {
  used: number;
  limit: number | null;
  remaining: number | null;
  unit?: string;
  exhausted: boolean;
  dateKey: string;
  resetLabel?: string;
  statusNote?: string;
  liveVerified?: boolean;
  checkedAtMs?: number;
}

interface QuotaStoreState {
  gemini: ProviderQuotaEntry;
  deepgram: ProviderQuotaEntry;
  groq: ProviderQuotaEntry;
}

const QUOTA_FILE_PATH = path.join(os.tmpdir(), 'mikedrop-api-quotas.json');

function getOptionalConfiguredLimit(envName: string): number | null {
  const raw = process.env[envName];
  if (!raw) return null;
  const parsed = Number(raw);
  return Number.isFinite(parsed) && parsed > 0 ? Math.round(parsed) : null;
}

function getTodayDateKeyUtc(): string {
  return new Date().toISOString().slice(0, 10);
}

function defaultQuotaState(): QuotaStoreState {
  const today = getTodayDateKeyUtc();
  return {
    gemini: {
      used: 0,
      limit: getOptionalConfiguredLimit('GEMINI_DAILY_LIMIT'),
      remaining: null,
      unit: 'aanvragen',
      exhausted: false,
      dateKey: today,
    },
    deepgram: {
      used: 0,
      limit: getOptionalConfiguredLimit('DEEPGRAM_QUOTA_LIMIT'),
      remaining: null,
      unit: 'USD',
      exhausted: false,
      dateKey: today,
    },
    groq: {
      used: 0,
      limit: getOptionalConfiguredLimit('GROQ_DAILY_LIMIT'),
      remaining: null,
      unit: 'aanvragen',
      exhausted: false,
      dateKey: today,
    },
  };
}

function loadQuotaState(): QuotaStoreState {
  const defaults = defaultQuotaState();
  try {
    if (!fs.existsSync(QUOTA_FILE_PATH)) return defaults;
    const raw = fs.readFileSync(QUOTA_FILE_PATH, 'utf8');
    const parsed = JSON.parse(raw) as Partial<QuotaStoreState>;
    const today = getTodayDateKeyUtc();

    const normEntry = (saved: Partial<ProviderQuotaEntry> | undefined, def: ProviderQuotaEntry): ProviderQuotaEntry => {
      if (!saved || saved.dateKey !== today) return def;
      return {
        used: Math.max(0, Number(saved.used) || 0),
        limit: typeof saved.limit === 'number' && Number.isFinite(saved.limit) && saved.limit > 0 ? saved.limit : def.limit,
        remaining: typeof saved.remaining === 'number' && Number.isFinite(saved.remaining) ? saved.remaining : def.remaining,
        unit: typeof saved.unit === 'string' && saved.unit ? saved.unit : def.unit,
        exhausted: Boolean(saved.exhausted),
        dateKey: today,
        resetLabel: typeof saved.resetLabel === 'string' ? saved.resetLabel : undefined,
        statusNote: typeof saved.statusNote === 'string' ? saved.statusNote : undefined,
        liveVerified: Boolean(saved.liveVerified),
        checkedAtMs: typeof saved.checkedAtMs === 'number' ? saved.checkedAtMs : undefined,
      };
    };

    return {
      gemini: normEntry(parsed.gemini, defaults.gemini),
      deepgram: normEntry(parsed.deepgram, defaults.deepgram),
      groq: normEntry(parsed.groq, defaults.groq),
    };
  } catch {
    return defaults;
  }
}

let quotaState: QuotaStoreState = loadQuotaState();

function persistQuotaState(): void {
  try {
    fs.writeFileSync(QUOTA_FILE_PATH, JSON.stringify(quotaState), 'utf8');
  } catch {
    // Non-fatal if tmpdir is read-only
  }
}

function ensureQuotaDatesFresh(): void {
  const today = getTodayDateKeyUtc();
  let changed = false;
  if (quotaState.gemini.dateKey !== today) {
    quotaState.gemini = { ...defaultQuotaState().gemini, dateKey: today };
    changed = true;
  }
  if (quotaState.deepgram.dateKey !== today) {
    quotaState.deepgram = {
      ...quotaState.deepgram,
      used: 0,
      exhausted: false,
      dateKey: today,
    };
    changed = true;
  }
  if (quotaState.groq.dateKey !== today) {
    quotaState.groq = { ...defaultQuotaState().groq, dateKey: today };
    changed = true;
  }
  if (changed) persistQuotaState();
}

function recordProviderUsage(
  provider: ProviderKey,
  opts?: { exhausted?: boolean }
): void {
  ensureQuotaDatesFresh();
  const entry = quotaState[provider];
  entry.used = entry.used + 1;
  if (entry.limit !== null && entry.remaining !== null && entry.remaining > 0 && provider === 'gemini') {
    entry.remaining = Math.max(0, entry.remaining - 1);
  }
  if (opts?.exhausted) {
    entry.exhausted = true;
  }
  persistQuotaState();
}

function markProviderExhausted(provider: ProviderKey): void {
  ensureQuotaDatesFresh();
  quotaState[provider].exhausted = true;
  if (provider === 'groq' || provider === 'gemini') {
    quotaState[provider].remaining = 0;
  }
  persistQuotaState();
}

function parseHeaderNumber(headers: Headers, name: string): number | null {
  const raw = headers.get(name);
  if (raw === null || raw.trim() === '') return null;
  const parsed = Number(raw);
  return Number.isFinite(parsed) ? parsed : null;
}

function captureGroqRateHeaders(headers: Headers): boolean {
  ensureQuotaDatesFresh();
  const limitReq = parseHeaderNumber(headers, 'x-ratelimit-limit-requests');
  const remReq = parseHeaderNumber(headers, 'x-ratelimit-remaining-requests');
  const resetReq = (headers.get('x-ratelimit-reset-requests') || '').trim();
  const limitAudio = parseHeaderNumber(headers, 'x-ratelimit-limit-audio-seconds');
  const remAudio = parseHeaderNumber(headers, 'x-ratelimit-remaining-audio-seconds');

  let updated = false;
  if (limitReq !== null && limitReq > 0) {
    quotaState.groq.limit = Math.round(limitReq);
    updated = true;
  }
  if (remReq !== null && remReq >= 0) {
    quotaState.groq.remaining = Math.round(remReq);
    quotaState.groq.exhausted = remReq <= 0;
    updated = true;
  }
  if (resetReq) {
    quotaState.groq.resetLabel = resetReq;
  }
  if (remAudio !== null && limitAudio !== null && limitAudio > 0) {
    quotaState.groq.statusNote = `Audio over: ${Math.round(remAudio)}/${Math.round(limitAudio)}s · Live via Groq`;
    updated = true;
  } else if (updated) {
    quotaState.groq.statusNote = resetReq
      ? `Live via Groq (reset over ${resetReq})`
      : 'Live opgehaald uit Groq-headers';
  }
  if (updated) {
    quotaState.groq.liveVerified = true;
    quotaState.groq.checkedAtMs = Date.now();
    persistQuotaState();
  }
  return updated;
}

function maybeExtractGeminiQuotaFromError(raw: string): void {
  const m =
    raw.match(/quota_limit_value["']?\s*[:=]\s*["']?(\d+)/i) ||
    raw.match(/quotaValue["']?\s*[:=]\s*["']?(\d+)/i);
  const val = m ? Number(m[1]) : NaN;
  if (Number.isFinite(val) && val > 0 && val <= 1_000_000) {
    ensureQuotaDatesFresh();
    quotaState.gemini.limit = Math.round(val);
    quotaState.gemini.remaining = 0;
    quotaState.gemini.exhausted = true;
    persistQuotaState();
  }
}

let lastLiveRefreshAtMs = 0;
let inFlightLiveRefresh: Promise<void> | null = null;

async function refreshLiveProviderQuotas(force = false): Promise<void> {
  ensureQuotaDatesFresh();
  const now = Date.now();
  if (!force && now - lastLiveRefreshAtMs < 45_000) {
    return;
  }
  if (inFlightLiveRefresh) {
    return inFlightLiveRefresh;
  }

  inFlightLiveRefresh = (async () => {
    const tasks: Array<Promise<void>> = [];

    // 1. Deepgram: live balances & original grant via Management API
    if (hasDeepgramKey()) {
      tasks.push(
        (async () => {
          const dgKey = (process.env.DEEPGRAM_API_KEY || '').trim();
          try {
            const pRes = await fetch('https://api.deepgram.com/v1/projects', {
              headers: { Authorization: `Token ${dgKey}` },
              signal: AbortSignal.timeout(6_000),
            });
            if (!pRes.ok) {
              quotaState.deepgram.liveVerified = false;
              quotaState.deepgram.statusNote = `Deepgram API HTTP ${pRes.status}`;
              return;
            }
            const pJson = (await pRes.json()) as { projects?: Array<{ project_id?: string }> };
            const projectId = pJson.projects?.[0]?.project_id;
            if (!projectId) {
              quotaState.deepgram.liveVerified = true;
              quotaState.deepgram.statusNote = 'Geen project gevonden op sleutel';
              return;
            }

            const [balRes, purRes] = await Promise.all([
              fetch(`https://api.deepgram.com/v1/projects/${encodeURIComponent(projectId)}/balances`, {
                headers: { Authorization: `Token ${dgKey}` },
                signal: AbortSignal.timeout(6_000),
              }),
              fetch(`https://api.deepgram.com/v1/projects/${encodeURIComponent(projectId)}/purchases?limit=50`, {
                headers: { Authorization: `Token ${dgKey}` },
                signal: AbortSignal.timeout(6_000),
              }).catch(() => null),
            ]);

            if (balRes.ok) {
              const balJson = (await balRes.json()) as {
                balances?: Array<{ amount?: number; units?: string }>;
              };
              const list = Array.isArray(balJson.balances) ? balJson.balances : [];
              const totalRemaining = list.reduce((sum, b) => sum + (Number(b.amount) || 0), 0);
              const unit = (list[0]?.units || 'USD').toUpperCase();

              let totalGranted: number | null = getOptionalConfiguredLimit('DEEPGRAM_QUOTA_LIMIT');
              if (purRes && purRes.ok) {
                const purJson = (await purRes.json()) as {
                  orders?: Array<{ amount?: number }>;
                  purchases?: Array<{ amount?: number }>;
                };
                const orders = Array.isArray(purJson.orders)
                  ? purJson.orders
                  : Array.isArray(purJson.purchases)
                    ? purJson.purchases
                    : [];
                const orderSum = orders.reduce((sum, o) => sum + (Number(o.amount) || 0), 0);
                if (orderSum > 0) totalGranted = orderSum;
              }

              quotaState.deepgram.remaining = Math.round(totalRemaining * 100) / 100;
              quotaState.deepgram.limit = totalGranted !== null ? Math.round(totalGranted * 100) / 100 : null;
              quotaState.deepgram.unit = unit;
              quotaState.deepgram.exhausted = totalRemaining <= 0;
              quotaState.deepgram.liveVerified = true;
              quotaState.deepgram.checkedAtMs = Date.now();
              quotaState.deepgram.statusNote = 'Live saldo via Deepgram API';
            } else {
              quotaState.deepgram.liveVerified = true;
              quotaState.deepgram.statusNote =
                balRes.status === 403
                  ? 'Sleutel actief (geen billing:read saldo-rechten)'
                  : `Saldo niet beschikbaar (HTTP ${balRes.status})`;
            }
          } catch {
            quotaState.deepgram.statusNote = 'Kon Deepgram-saldo niet ophalen';
          }
        })()
      );
    }

    // 2. Groq: read rate-limit headers via lightweight probe if unknown or forced refresh
    if (hasGroqKey()) {
      const staleOrUnknown =
        quotaState.groq.limit === null ||
        quotaState.groq.remaining === null ||
        (force && Date.now() - (quotaState.groq.checkedAtMs || 0) > 20_000);

      if (staleOrUnknown) {
        tasks.push(
          (async () => {
            const groqKey = (process.env.GROQ_API_KEY || '').trim();
            try {
              const mRes = await fetch('https://api.groq.com/openai/v1/models', {
                headers: { Authorization: `Bearer ${groqKey}` },
                signal: AbortSignal.timeout(6_000),
              });
              if (mRes.status === 401 || mRes.status === 403) {
                quotaState.groq.liveVerified = false;
                quotaState.groq.exhausted = false;
                quotaState.groq.remaining = null;
                quotaState.groq.limit = null;
                quotaState.groq.checkedAtMs = Date.now();
                quotaState.groq.statusNote = 'API-sleutel ongeldig of geweigerd';
                return;
              }
              captureGroqRateHeaders(mRes.headers);
              if (!mRes.ok) {
                quotaState.groq.checkedAtMs = Date.now();
                quotaState.groq.statusNote =
                  mRes.status === 429
                    ? quotaState.groq.statusNote || 'Groq rate-limit (429)'
                    : `Groq status HTTP ${mRes.status}`;
                return;
              }

              quotaState.groq.liveVerified = true;
              quotaState.groq.checkedAtMs = Date.now();
              const modelsJson = (await mRes.json().catch(() => null)) as {
                data?: Array<{ id?: string }>;
              } | null;
              const modelIds = (modelsJson?.data ?? [])
                .map((m) => (m.id || '').trim())
                .filter((id) => Boolean(id) && !/whisper|tts|guard|playai|orpheus/i.test(id));
              const probeModel =
                modelIds.find((id) => id === 'llama-3.1-8b-instant') ||
                modelIds.find((id) => id === 'llama-3.3-70b-versatile') ||
                modelIds[0] ||
                'llama-3.3-70b-versatile';

              if (quotaState.groq.limit === null || quotaState.groq.remaining === null) {
                const probeRes = await fetch('https://api.groq.com/openai/v1/chat/completions', {
                  method: 'POST',
                  headers: {
                    Authorization: `Bearer ${groqKey}`,
                    'Content-Type': 'application/json',
                  },
                  body: JSON.stringify({
                    model: probeModel,
                    max_tokens: 1,
                    temperature: 0,
                    messages: [{ role: 'user', content: 'ok' }],
                  }),
                  signal: AbortSignal.timeout(8_000),
                });
                const gotHeaders = captureGroqRateHeaders(probeRes.headers);
                if (probeRes.ok && !gotHeaders) {
                  quotaState.groq.liveVerified = true;
                  quotaState.groq.exhausted = false;
                  quotaState.groq.checkedAtMs = Date.now();
                  quotaState.groq.statusNote = 'Sleutel actief (geen limiet-headers ontvangen)';
                } else if (probeRes.status === 429) {
                  quotaState.groq.checkedAtMs = Date.now();
                  const errTxt = await probeRes.text().catch(() => '');
                  if (/day|daily|rpd|tpd/i.test(errTxt)) {
                    markProviderExhausted('groq');
                  } else if (!gotHeaders) {
                    quotaState.groq.statusNote = 'Groq tijdelijke limiet (429)';
                  }
                } else if (probeRes.status === 401 || probeRes.status === 403) {
                  quotaState.groq.liveVerified = false;
                  quotaState.groq.exhausted = false;
                  quotaState.groq.remaining = null;
                  quotaState.groq.checkedAtMs = Date.now();
                  quotaState.groq.statusNote = 'API-sleutel ongeldig of geweigerd';
                } else if (!probeRes.ok && !gotHeaders) {
                  quotaState.groq.checkedAtMs = Date.now();
                  quotaState.groq.statusNote = `Sleutel actief (${probeModel} HTTP ${probeRes.status})`;
                }
              }
            } catch {
              quotaState.groq.checkedAtMs = Date.now();
              quotaState.groq.statusNote = 'Kon Groq-limiet niet ophalen';
            }
          })()
        );
      }
    }

    // 3. Gemini: free metadata check (0 quota cost) to verify key is valid
    if (hasGeminiKey()) {
      const staleCheck = Date.now() - (quotaState.gemini.checkedAtMs || 0) > 60_000 || force;
      if (staleCheck) {
        tasks.push(
          (async () => {
            const gemKey = (process.env.GEMINI_API_KEY || '').trim();
            try {
              const res = await fetch(
                `https://generativelanguage.googleapis.com/v1beta/models?pageSize=1&key=${encodeURIComponent(gemKey)}`,
                { signal: AbortSignal.timeout(6_000) }
              );
              quotaState.gemini.liveVerified = res.ok;
              quotaState.gemini.checkedAtMs = Date.now();
              if (!res.ok) {
                quotaState.gemini.statusNote =
                  res.status === 400 || res.status === 403
                    ? 'API-sleutel ongeldig of geweigerd'
                    : `Gemini status HTTP ${res.status}`;
              }
            } catch {
              quotaState.gemini.statusNote = 'Kon Gemini-sleutel niet controleren';
            }
          })()
        );
      }
    }

    await Promise.allSettled(tasks);
    lastLiveRefreshAtMs = Date.now();
    persistQuotaState();
  })();

  try {
    await inFlightLiveRefresh;
  } finally {
    inFlightLiveRefresh = null;
  }
}

function getQuotaSnapshot() {
  ensureQuotaDatesFresh();
  const availableGeminiModels =
    FREE_FALLBACK_MODELS.filter((m) => !isModelInCooldown(m)).length +
    (isModelInCooldown(TRANSCRIBE_AUDIO_MODEL) ? 0 : 1);
  const totalGeminiModels = FREE_FALLBACK_MODELS.length + 1;
  const allGeminiModelsInCooldown = availableGeminiModels === 0;

  // Build honest Gemini snapshot
  const gemEntry = quotaState.gemini;
  const gemConfigured = hasGeminiKey();
  const gemExhausted = !gemConfigured || gemEntry.exhausted || allGeminiModelsInCooldown;
  const gemLimit = gemEntry.limit;
  const gemRemaining =
    !gemConfigured
      ? 0
      : gemExhausted
        ? 0
        : gemLimit !== null
          ? Math.max(0, gemLimit - gemEntry.used)
          : null;
  const gemDisplay = !gemConfigured
    ? 'Niet ingesteld'
    : gemLimit !== null && gemRemaining !== null
      ? `${gemRemaining}/${gemLimit}`
      : gemExhausted
        ? `Opgebruikt (${gemEntry.used} vandaag)`
        : `${gemEntry.used} gebruikt vandaag`;
  const gemNote = !gemConfigured
    ? 'Sleutel niet ingesteld'
    : gemExhausted
      ? 'Daglimiet bereikt (429)'
      : gemLimit !== null
        ? `${gemEntry.used} gebruikt · ${availableGeminiModels}/${totalGeminiModels} modellen vrij`
        : `${availableGeminiModels}/${totalGeminiModels} modellen vrij · Google API geeft geen totaalcijfer vrij`;

  // Build Deepgram snapshot
  const dgEntry = quotaState.deepgram;
  const dgConfigured = hasDeepgramKey();
  const dgUnit = (dgEntry.unit || 'USD').toUpperCase();
  const fmtCurrency = (val: number) => (dgUnit === 'USD' ? `$${val.toFixed(2)}` : `${val.toFixed(2)} ${dgUnit}`);
  const dgDisplay = !dgConfigured
    ? 'Niet ingesteld'
    : dgEntry.remaining !== null && dgEntry.limit !== null
      ? `${fmtCurrency(dgEntry.remaining)} / ${fmtCurrency(dgEntry.limit)}`
      : dgEntry.remaining !== null
        ? `${fmtCurrency(dgEntry.remaining)} over`
        : `${dgEntry.used} gebruikt vandaag`;
  const dgNote = !dgConfigured
    ? 'Sleutel niet ingesteld'
    : dgEntry.statusNote || 'Via Deepgram API';

  // Build Groq snapshot
  const grEntry = quotaState.groq;
  const grConfigured = hasGroqKey();
  const grInvalid = grConfigured && grEntry.statusNote === 'API-sleutel ongeldig of geweigerd';
  const grExhausted = !grConfigured || grEntry.exhausted || (grEntry.remaining !== null && grEntry.remaining <= 0);
  const grDisplay = !grConfigured
    ? 'Niet ingesteld'
    : grInvalid
      ? 'Sleutel ongeldig'
      : grEntry.remaining !== null && grEntry.limit !== null
        ? `${grEntry.remaining}/${grEntry.limit}`
        : `${grEntry.used} gebruikt vandaag`;
  const grNote = !grConfigured
    ? 'Sleutel niet ingesteld'
    : grInvalid
      ? grEntry.statusNote || 'API-sleutel ongeldig of geweigerd'
      : grExhausted
        ? 'Limiet bereikt (429)'
        : grEntry.statusNote || `${grEntry.used} gebruikt vandaag`;

  return {
    gemini: {
      configured: gemConfigured,
      liveVerified: Boolean(gemEntry.liveVerified),
      used: gemEntry.used,
      remaining: gemRemaining,
      limit: gemLimit,
      unit: 'aanvragen',
      displayValue: gemDisplay,
      statusNote: gemNote,
      exhausted: gemExhausted,
      period: 'dag' as const,
    },
    deepgram: {
      configured: dgConfigured,
      liveVerified: Boolean(dgEntry.liveVerified),
      used: dgEntry.used,
      remaining: dgConfigured ? dgEntry.remaining : 0,
      limit: dgConfigured ? dgEntry.limit : null,
      unit: dgUnit,
      displayValue: dgDisplay,
      statusNote: dgNote,
      exhausted: !dgConfigured || dgEntry.exhausted,
      period: 'tegoed' as const,
    },
    groq: {
      configured: grConfigured,
      liveVerified: Boolean(grEntry.liveVerified),
      used: grEntry.used,
      remaining: dgOrNull(grConfigured, grExhausted, grEntry.remaining),
      limit: grConfigured ? grEntry.limit : null,
      unit: 'aanvragen',
      displayValue: grDisplay,
      statusNote: grNote,
      exhausted: grExhausted,
      period: 'dag' as const,
    },
  };
}

function dgOrNull(configured: boolean, exhausted: boolean, remaining: number | null): number | null {
  if (!configured) return 0;
  if (exhausted) return 0;
  return remaining;
}

function mimeToExtension(mime: string): string {
  switch (mime) {
    case 'audio/mp4':
      return 'm4a';
    case 'audio/mp3':
      return 'mp3';
    case 'audio/wav':
      return 'wav';
    case 'audio/ogg':
      return 'ogg';
    case 'audio/flac':
      return 'flac';
    case 'audio/aac':
      return 'aac';
    default:
      return 'webm';
  }
}

interface GeminiErrorInfo {
  status: number;
  message: string;
  retryAfterSec?: number;
  quotaType?: 'minute' | 'daily' | 'other';
}

function parseRetryAfterSeconds(raw: string): number {
  const secMatch = raw.match(/retry\s*(?:in|after)?\s*([\d.]+)\s*s/i) ||
    raw.match(/"retryDelay"\s*:\s*"([\d.]+)s"/i);
  if (secMatch) {
    const parsed = Math.ceil(Number(secMatch[1]));
    if (Number.isFinite(parsed) && parsed > 0) {
      return Math.min(300, Math.max(30, parsed));
    }
  }
  return 60;
}

function extractGeminiError(err: unknown): GeminiErrorInfo {
  const raw = err instanceof Error ? err.message : String(err);
  if (raw.includes('PERMISSION_DENIED') || raw.includes('API_KEY_INVALID') || raw.includes('401') || raw.includes('403')) {
    return {
      status: 403,
      message: 'API-sleutel ontbreekt of is ongeldig. Controleer je sleutels in Settings > Secrets.',
    };
  }
  if (raw.includes('RESOURCE_EXHAUSTED') || raw.includes('429')) {
    const lower = raw.toLowerCase();
    const isDaily =
      lower.includes('perday') ||
      lower.includes('per day') ||
      lower.includes('requestsperday') ||
      lower.includes('daily');
    const retryAfterSec = parseRetryAfterSeconds(raw);
    if (isDaily) {
      const hasBackup = hasDeepgramKey() || hasGroqKey();
      return {
        status: 429,
        quotaType: 'daily',
        retryAfterSec: 300,
        message: hasBackup
          ? 'Daglimiet (429) van alle gratis modellen (Gemini, Deepgram/Groq) bereikt. Probeer later opnieuw.'
          : 'Daglimiet (429) van alle gratis Gemini-modellen bereikt. Voeg DEEPGRAM_API_KEY of GROQ_API_KEY toe in Settings > Secrets voor gratis extra capaciteit.',
      };
    }
    return {
      status: 429,
      quotaType: 'minute',
      retryAfterSec,
      message: `Limiet (429) bereikt — wacht ${retryAfterSec}s en probeer opnieuw.`,
    };
  }
  if (!hasGeminiKey() && !hasDeepgramKey() && !hasGroqKey()) {
    return {
      status: 500,
      message: 'Geen API-sleutel geconfigureerd op de server. Stel GEMINI_API_KEY, DEEPGRAM_API_KEY of GROQ_API_KEY in via Settings > Secrets.',
    };
  }
  return {
    status: 500,
    message: `Transcriptie mislukt: ${raw.slice(0, 220)}`,
  };
}

const FREE_FALLBACK_MODELS = [
  'gemini-helium',
  'gemini-3.5-flash-lite',
  'gemini-4-hydrogen',
] as const;
const TRANSCRIBE_AUDIO_MODEL = 'gemini-3.5-transcribe';
const modelDailyCooldownUntilMs = new Map<string, number>();
const MODEL_DAILY_COOLDOWN_MS = 60 * 60 * 1000;

function isModelInCooldown(model: string): boolean {
  const until = modelDailyCooldownUntilMs.get(model) ?? 0;
  return Date.now() < until;
}

function markModelCooldown(model: string, quotaType?: string): void {
  if (quotaType === 'daily') {
    modelDailyCooldownUntilMs.set(model, Date.now() + MODEL_DAILY_COOLDOWN_MS);
  }
}

function isRetryableModelError(err: unknown): boolean {
  const info = extractGeminiError(err);
  if (info.status === 403) return false;
  if (info.status === 429) return true;
  const raw = (err instanceof Error ? err.message : String(err)).toLowerCase();
  return (
    raw.includes('404') ||
    raw.includes('not_found') ||
    raw.includes('503') ||
    raw.includes('unavailable') ||
    raw.includes('overloaded')
  );
}

async function createInteractionWithFallback(
  params: Record<string, unknown>
): Promise<{ interaction: { output_text?: string }; usedModel: string; usedFallback: boolean }> {
  let lastErr: unknown = null;

  for (let i = 0; i < FREE_FALLBACK_MODELS.length; i++) {
    const model = FREE_FALLBACK_MODELS[i];
    if (isModelInCooldown(model)) continue;

    try {
      recordProviderUsage('gemini');
      const interaction = (await ai.interactions.create({
        ...params,
        model,
        stream: false,
      } as never)) as { output_text?: string };
      return { interaction, usedModel: model, usedFallback: i > 0 };
    } catch (err) {
      lastErr = err;
      const rawErrMsg = err instanceof Error ? err.message : String(err);
      maybeExtractGeminiQuotaFromError(rawErrMsg);
      const info = extractGeminiError(err);
      if (!isRetryableModelError(err)) throw err;
      markModelCooldown(model, info.quotaType);
      console.warn(
        `[gemini fallback] ${model} failed (${info.status}${info.quotaType ? `/${info.quotaType}` : ''}) — trying next free model`
      );
    }
  }

  markProviderExhausted('gemini');
  throw lastErr ?? new Error('RESOURCE_EXHAUSTED: RequestsPerDay limit reached across all free models');
}

function parseTranscribeModelText(
  rawText: string,
  totalDur: number,
  knownSpeakers: KnownSpeakerInput[]
): DiarizedSegmentOutput[] {
  const cleaned = rawText.trim();
  if (!cleaned || cleaned.includes('[GEEN_SPRAAK]')) return [];

  const knownMap = new Map<string, KnownSpeakerInput>();
  for (const s of knownSpeakers) {
    if (s.name) knownMap.set(s.name.trim().toLowerCase(), s);
  }

  const lines = cleaned
    .split(/\r?\n+/)
    .map((l) => l.trim())
    .filter(Boolean);

  const parsedLines: Array<{ speakerId: string; speakerLabel: string; text: string }> = [];
  for (const line of lines) {
    const match = line.match(/^\[?((?:Spreker|Speaker)\s*\d+|[^:\]\n]{2,28})\]?\s*:\s*(.+)$/i);
    if (match) {
      const label = match[1].trim();
      const text = match[2].trim();
      if (!text) continue;
      const known = knownMap.get(label.toLowerCase());
      const numMatch = label.match(/^spreker\s*(\d+)$/i);
      const speakerId = known?.id || (numMatch ? `speaker-${numMatch[1]}` : 'speaker-1');
      parsedLines.push({ speakerId, speakerLabel: known?.name || label, text });
    } else {
      parsedLines.push({ speakerId: 'speaker-1', speakerLabel: 'Spreker 1', text: line });
    }
  }

  if (parsedLines.length === 0) return [];
  const step = Math.max(1, totalDur / parsedLines.length);
  return parsedLines.map((item, idx) => ({
    speakerId: item.speakerId,
    speakerLabel: item.speakerLabel,
    voiceProfile: '',
    startOffsetSec: Math.round(idx * step),
    endOffsetSec: Math.max(Math.round(idx * step) + 1, Math.round((idx + 1) * step)),
    text: item.text,
  }));
}

const GENERIC_SPEAKER_LABEL_RE = /^(?:spreker|speaker|onbekende spreker)\s*\d*$/i;
const SELF_INTRO_NON_NAMES = new Set([
  'ik', 'jij', 'je', 'u', 'hij', 'zij', 'ze', 'wij', 'we', 'jullie', 'mij', 'me', 'hem', 'haar', 'ons', 'hen', 'hun',
  'dit', 'dat', 'deze', 'die', 'het', 'een', 'de', 'het', 'alles', 'niets', 'iets', 'iemand', 'niemand', 'iedereen', 'allemaal',
  'goed', 'slecht', 'beter', 'klaar', 'bezig', 'blij', 'boos', 'moe', 'thuis', 'onderweg', 'zeker', 'bang', 'benieuwd',
  'nieuw', 'oud', 'terug', 'weg', 'hier', 'daar', 'echt', 'gewoon', 'eigenlijk', 'natuurlijk', 'misschien', 'soms',
  'vandaag', 'morgen', 'gisteren', 'straks', 'direct', 'meteen', 'alvast', 'samen', 'alleen', 'ook', 'nog', 'wel', 'niet',
  'ja', 'nee', 'ok', 'oke', 'oké', 'hallo', 'hoi', 'hey', 'dag', 'goedemorgen', 'goedemiddag', 'goedenavond',
  'vriendelijke', 'hartelijke', 'groeten', 'wie', 'wat', 'waar', 'wanneer', 'waarom', 'hoe',
  'spreker', 'speaker', 'collega', 'klant', 'manager', 'dokter', 'meester', 'meneer', 'mevrouw',
  'going', 'here', 'fine', 'good', 'ready', 'sorry', 'sure', 'fine', 'back', 'there', 'now', 'home',
]);

function isGenericSpeakerLabel(label: string, id = ''): boolean {
  const clean = label.trim();
  if (!clean) return true;
  if (GENERIC_SPEAKER_LABEL_RE.test(clean)) return true;
  if (id && clean.toLowerCase() === id.trim().toLowerCase()) return true;
  return false;
}

function extractSelfIntroducedName(text: string): string | null {
  const patterns: RegExp[] = [
    /(?:^|[.!?,]\s*|\b)(?:ik ben|ik heet|mijn naam is|m'n naam is)\s+([A-ZÀ-Ý][a-zà-ÿ'’-]{1,22})(?:\s+([A-ZÀ-Ý][a-zà-ÿ'’-]{1,22}))?\b/,
    /(?:^|[.!?,]\s*)(?:ja[,]?\s+|hallo[,]?\s+|hoi[,]?\s+|hey[,]?\s+|dag[,]?\s+)?(?:met|dit is|hier is|hier spreekt)\s+([A-ZÀ-Ý][a-zà-ÿ'’-]{1,22})\b/,
    /(?:^|[.!?,]\s*)([A-ZÀ-Ý][a-zà-ÿ'’-]{1,22})\s+(?:hier|spreekt)\b/,
    /(?:^|[.!?,]\s*|\b)(?:I am|I'm|my name is|this is)\s+([A-Z][a-z'’-]{1,22})\b/,
  ];

  for (const re of patterns) {
    const m = text.match(re);
    if (!m?.[1]) continue;
    const first = m[1].trim();
    if (SELF_INTRO_NON_NAMES.has(first.toLowerCase())) continue;
    if (first.length < 2) continue;
    const second = m[2]?.trim();
    if (second && !SELF_INTRO_NON_NAMES.has(second.toLowerCase()) && second.length >= 2) {
      return `${first} ${second}`;
    }
    return first;
  }
  return null;
}

function applySelfIntroductionNaming(
  segments: DiarizedSegmentOutput[],
  knownSpeakers: KnownSpeakerInput[]
): DiarizedSegmentOutput[] {
  if (segments.length === 0) return segments;
  const knownById = new Map(knownSpeakers.map((k) => [k.id.trim(), k]));
  const discoveredBySpeakerId = new Map<string, string>();

  for (const seg of segments) {
    const known = knownById.get(seg.speakerId);
    const hasCustomKnown = known && !isGenericSpeakerLabel(known.name, known.id);
    if (hasCustomKnown) continue;
    if (!isGenericSpeakerLabel(seg.speakerLabel, seg.speakerId)) {
      if (!discoveredBySpeakerId.has(seg.speakerId)) {
        discoveredBySpeakerId.set(seg.speakerId, seg.speakerLabel.trim());
      }
      continue;
    }
    const foundName = extractSelfIntroducedName(seg.text);
    if (foundName && !discoveredBySpeakerId.has(seg.speakerId)) {
      discoveredBySpeakerId.set(seg.speakerId, foundName);
    }
  }

  if (discoveredBySpeakerId.size === 0) return segments;
  return segments.map((seg) => {
    const discovered = discoveredBySpeakerId.get(seg.speakerId);
    if (!discovered) return seg;
    if (!isGenericSpeakerLabel(seg.speakerLabel, seg.speakerId)) return seg;
    return {
      ...seg,
      speakerLabel: discovered,
    };
  });
}

function cleanStringList(input: unknown, maxItems = 10): string[] {
  if (!Array.isArray(input)) return [];
  const seen = new Set<string>();
  const out: string[] = [];
  for (const raw of input) {
    if (typeof raw !== 'string') continue;
    const item = raw.trim().replace(/\s+/g, ' ');
    if (item.length < 2 || item.length > 60) continue;
    const key = item.toLowerCase();
    if (seen.has(key)) continue;
    seen.add(key);
    out.push(item);
    if (out.length >= maxItems) break;
  }
  return out;
}

function extractDeterministicSpeakerFacts(segments: DiarizedSegmentOutput[]): SpeakerUpdateOutput[] {
  const bySpeaker = new Map<string, SpeakerUpdateOutput>();
  const ensure = (seg: DiarizedSegmentOutput) => {
    let cur = bySpeaker.get(seg.speakerId);
    if (!cur) {
      cur = { speakerId: seg.speakerId, speakerLabel: seg.speakerLabel };
      bySpeaker.set(seg.speakerId, cur);
    }
    return cur;
  };

  for (const seg of segments) {
    const txt = seg.text;

    const partnerMatch = txt.match(
      /\bmijn\s+(?:vrouw|man|partner|echtgenote|echtgenoot|vriendin|vriend)\s+(?:heet\s+|is\s+)?([A-ZÀ-Ý][a-zà-ÿ'’-]{1,22})\b/
    );
    if (partnerMatch?.[1] && !SELF_INTRO_NON_NAMES.has(partnerMatch[1].toLowerCase())) {
      const upd = ensure(seg);
      if (!upd.partnerName) upd.partnerName = partnerMatch[1].trim();
    }

    const childRe =
      /\b(?:mijn|onze)\s+(?:zoon|dochter|zoontje|dochtertje|kind)\s+(?:heet\s+|is\s+)?([A-ZÀ-Ý][a-zà-ÿ'’-]{1,22})\b/g;
    let cm: RegExpExecArray | null;
    while ((cm = childRe.exec(txt)) !== null) {
      const child = cm[1]?.trim();
      if (child && !SELF_INTRO_NON_NAMES.has(child.toLowerCase())) {
        const upd = ensure(seg);
        const list = upd.children || [];
        if (!list.some((x) => x.toLowerCase() === child.toLowerCase())) {
          upd.children = [...list, child];
        }
      }
    }

    const addrMatch = txt.match(
      /\bik woon\s+(?:in|op|aan)\s+(?:de\s+|het\s+)?([A-ZÀ-Ýa-zà-ÿ0-9'’.,\s-]{3,55})(?:[.!?]|$)/i
    );
    if (addrMatch?.[1]) {
      const addr = addrMatch[1].trim().replace(/[,.;]+$/, '');
      if (addr.length >= 3 && !/^(een|het|mijn|ons|hier|daar|nu|al)\b/i.test(addr)) {
        const upd = ensure(seg);
        if (!upd.address) upd.address = addr;
      }
    }
  }

  return Array.from(bySpeaker.values()).filter(
    (u) => Boolean(u.partnerName || u.address || (u.children && u.children.length > 0))
  );
}

function normalizeSpeakerUpdates(
  llmUpdates: unknown,
  segments: DiarizedSegmentOutput[]
): SpeakerUpdateOutput[] {
  const merged = new Map<string, SpeakerUpdateOutput>();
  const labelById = new Map<string, string>();
  for (const s of segments) {
    if (!labelById.has(s.speakerId)) labelById.set(s.speakerId, s.speakerLabel);
  }

  const upsert = (raw: Partial<SpeakerUpdateOutput>) => {
    const id = typeof raw.speakerId === 'string' ? raw.speakerId.trim() : '';
    if (!id) return;
    const prev = merged.get(id) || {
      speakerId: id,
      speakerLabel:
        (typeof raw.speakerLabel === 'string' && raw.speakerLabel.trim()) ||
        labelById.get(id) ||
        undefined,
    };

    const partner = typeof raw.partnerName === 'string' ? raw.partnerName.trim().slice(0, 60) : '';
    if (partner && !prev.partnerName) prev.partnerName = partner;

    const address = typeof raw.address === 'string' ? raw.address.trim().slice(0, 120) : '';
    if (address && !prev.address) prev.address = address;

    const children = cleanStringList(raw.children, 10);
    if (children.length > 0) {
      const existing = prev.children || [];
      const seen = new Set(existing.map((x) => x.toLowerCase()));
      prev.children = [...existing, ...children.filter((c) => !seen.has(c.toLowerCase()))];
    }

    const hobbies = cleanStringList(raw.hobbies, 12);
    if (hobbies.length > 0) {
      const existing = prev.hobbies || [];
      const seen = new Set(existing.map((x) => x.toLowerCase()));
      prev.hobbies = [...existing, ...hobbies.filter((h) => !seen.has(h.toLowerCase()))];
    }

    const notes = typeof raw.notes === 'string' ? raw.notes.trim().slice(0, 220) : '';
    if (notes) {
      if (!prev.notes) {
        prev.notes = notes;
      } else if (!prev.notes.toLowerCase().includes(notes.toLowerCase())) {
        prev.notes = `${prev.notes}; ${notes}`.slice(0, 260);
      }
    }

    if (
      prev.partnerName ||
      prev.address ||
      (prev.children && prev.children.length > 0) ||
      (prev.hobbies && prev.hobbies.length > 0) ||
      prev.notes
    ) {
      merged.set(id, prev);
    }
  };

  if (Array.isArray(llmUpdates)) {
    for (const item of llmUpdates) {
      if (item && typeof item === 'object') {
        upsert(item as Partial<SpeakerUpdateOutput>);
      }
    }
  }

  for (const det of extractDeterministicSpeakerFacts(segments)) {
    upsert(det);
  }

  return Array.from(merged.values());
}

async function transcribeWithDeepgram(params: {
  cleanBase64: string;
  safeMime: string;
  totalDur: number;
  languageHint: string;
  diarize: boolean;
}): Promise<Partial<DiarizationResult>> {
  const apiKey = (process.env.DEEPGRAM_API_KEY || '').trim();
  if (!apiKey) throw new Error('DEEPGRAM_API_KEY missing');

  const query = new URLSearchParams({
    model: 'nova-2',
    smart_format: 'true',
    punctuate: 'true',
  });
  if (params.diarize) {
    query.set('diarize', 'true');
    query.set('utterances', 'true');
    query.set('utt_split', '0.6');
  }
  if (params.languageHint === 'auto') {
    query.set('detect_language', 'true');
  } else if (params.languageHint) {
    query.set('language', params.languageHint);
  }

  const audioBuffer = Buffer.from(params.cleanBase64, 'base64');
  recordProviderUsage('deepgram');
  const upstream = await fetch(`https://api.deepgram.com/v1/listen?${query.toString()}`, {
    method: 'POST',
    headers: {
      Authorization: `Token ${apiKey}`,
      'Content-Type': params.safeMime,
    },
    body: audioBuffer,
    signal: AbortSignal.timeout(120_000),
  });

  if (!upstream.ok) {
    const errText = await upstream.text().catch(() => '');
    if (upstream.status === 402 || upstream.status === 403 || upstream.status === 429) {
      const lower = errText.toLowerCase();
      if (upstream.status === 402 || lower.includes('credit') || lower.includes('balance') || lower.includes('quota') || lower.includes('limit')) {
        markProviderExhausted('deepgram');
      }
    }
    throw new Error(`Deepgram ${upstream.status}: ${errText.slice(0, 220)}`);
  }

  const data = (await upstream.json()) as {
    results?: {
      utterances?: Array<{
        speaker?: number;
        start?: number;
        end?: number;
        transcript?: string;
      }>;
      channels?: Array<{
        detected_language?: string;
        alternatives?: Array<{
          transcript?: string;
          words?: Array<{
            speaker?: number;
            start?: number;
            end?: number;
            punctuated_word?: string;
            word?: string;
          }>;
        }>;
      }>;
    };
  };

  const detectedLang = data.results?.channels?.[0]?.detected_language || params.languageHint;
  const utterances = Array.isArray(data.results?.utterances) ? data.results.utterances : [];
  const alt = data.results?.channels?.[0]?.alternatives?.[0];
  const rawWords = Array.isArray(alt?.words) ? alt.words : [];
  const segments: DiarizedSegmentOutput[] = [];

  const SHORT_REACTION_WORDS = new Set([
    'ja', 'nee', 'oké', 'oke', 'ok', 'klopt', 'precies', 'juist', 'echt',
    'wat', 'hoi', 'hallo', 'dag', 'goed', 'top', 'fijn', 'prima', 'zeker',
    'huh', 'hmm', 'hm', 'aha', 'oh', 'ow', 'sorry', 'bedankt', 'merci',
    'yes', 'no', 'yeah', 'yep', 'nope', 'right', 'okay', 'sure', 'thanks',
  ]);

  if (params.diarize && rawWords.length > 0) {
    // Normalize word stream and smooth isolated 1-word acoustic flickers (unless real backchannel)
    const normalizedWords = rawWords
      .map((w) => ({
        speaker: typeof w.speaker === 'number' && Number.isFinite(w.speaker) ? w.speaker : 0,
        start: Math.max(0, Number(w.start) || 0),
        end: Math.max(0, Number(w.end) || (Number(w.start) || 0) + 0.2),
        token: (w.punctuated_word || w.word || '').trim(),
      }))
      .filter((w) => w.token.length > 0);

    for (let i = 1; i < normalizedWords.length - 1; i++) {
      const prev = normalizedWords[i - 1];
      const curr = normalizedWords[i];
      const next = normalizedWords[i + 1];
      if (prev.speaker === next.speaker && curr.speaker !== prev.speaker) {
        const cleanWord = curr.token.toLowerCase().replace(/[^a-zà-ÿ0-9]/gi, '');
        const gapBefore = curr.start - prev.end;
        const gapAfter = next.start - curr.end;
        if (!SHORT_REACTION_WORDS.has(cleanWord) && gapBefore < 0.35 && gapAfter < 0.35) {
          curr.speaker = prev.speaker;
        }
      }
    }

    if (normalizedWords.length > 0) {
      let currentSpk = normalizedWords[0].speaker;
      let currentStart = normalizedWords[0].start;
      let currentEnd = normalizedWords[0].end;
      let currentWords: string[] = [];

      const flush = () => {
        const text = currentWords.join(' ').trim();
        if (!text) return;
        const spkNum = currentSpk + 1;
        const startSec = Math.max(0, Math.round(currentStart * 10) / 10);
        const endSec = Math.max(startSec + 0.5, Math.round(currentEnd * 10) / 10);
        segments.push({
          speakerId: `speaker-${spkNum}`,
          speakerLabel: `Spreker ${spkNum}`,
          voiceProfile: '',
          startOffsetSec: startSec,
          endOffsetSec: endSec,
          text,
        });
      };

      for (const w of normalizedWords) {
        const pauseGap = currentWords.length > 0 ? w.start - currentEnd : 0;
        const turnDur = currentWords.length > 0 ? w.end - currentStart : 0;
        const speakerChanged = w.speaker !== currentSpk;
        const longPauseSplit = pauseGap > 2.4 && currentWords.length >= 3;
        const maxLengthSplit = turnDur > 45 && /[.!?]$/.test(currentWords[currentWords.length - 1] || '');

        if (currentWords.length > 0 && (speakerChanged || longPauseSplit || maxLengthSplit)) {
          flush();
          currentSpk = w.speaker;
          currentStart = w.start;
          currentWords = [];
        }
        currentWords.push(w.token);
        currentEnd = Math.max(currentEnd, w.end);
      }
      flush();
    }
  } else if (utterances.length > 0) {
    for (const u of utterances) {
      const text = (u.transcript || '').trim();
      if (!text) continue;
      const spkIdx = typeof u.speaker === 'number' && Number.isFinite(u.speaker) ? u.speaker : 0;
      const spkNum = spkIdx + 1;
      const start = Math.max(0, Math.round((Number(u.start) || 0) * 10) / 10);
      const end = Math.max(start + 1, Math.round((Number(u.end) || start + 2) * 10) / 10);
      segments.push({
        speakerId: `speaker-${spkNum}`,
        speakerLabel: `Spreker ${spkNum}`,
        voiceProfile: '',
        startOffsetSec: start,
        endOffsetSec: end,
        text,
      });
    }
  } else {
    const text = (alt?.transcript || '').trim();
    if (text) {
      segments.push({
        speakerId: 'speaker-1',
        speakerLabel: 'Spreker 1',
        voiceProfile: '',
        startOffsetSec: 0,
        endOffsetSec: Math.max(1, params.totalDur),
        text,
      });
    }
  }

  return {
    isSpeechDetected: segments.length > 0,
    language: detectedLang,
    topic: '',
    segments,
  };
}

function normalizeMonotonicOffsets(
  segments: DiarizedSegmentOutput[],
  totalDur: number
): DiarizedSegmentOutput[] {
  if (segments.length === 0) return [];
  const safeTotal = Math.max(1, totalDur);

  // Detect if model returned all-zero or out-of-order / outlier timestamps
  let nonZeroCount = 0;
  let backwardJumps = 0;
  for (let i = 0; i < segments.length; i++) {
    if (segments[i].startOffsetSec > 0.2) nonZeroCount++;
    if (i > 0 && segments[i].startOffsetSec + 1.5 < segments[i - 1].startOffsetSec) {
      backwardJumps++;
    }
  }

  const firstSpikesAhead =
    segments.length >= 2 &&
    segments[0].startOffsetSec > segments[1].startOffsetSec + 10;
  const allZero = segments.length > 1 && nonZeroCount === 0;
  const heavilyScrambled =
    (segments.length >= 3 && backwardJumps / (segments.length - 1) > 0.35) ||
    (firstSpikesAhead && backwardJumps >= 1);

  if (allZero || heavilyScrambled) {
    const weights = segments.map((s) => Math.max(12, s.text.length));
    const sumWeights = weights.reduce((acc, w) => acc + w, 0) || 1;
    let cursor = 0;
    return segments.map((seg, idx) => {
      const slice = (weights[idx] / sumWeights) * safeTotal;
      const start = Math.round(cursor * 10) / 10;
      cursor = Math.min(safeTotal, cursor + slice);
      const end = Math.max(start + 1, Math.round(cursor * 10) / 10);
      return {
        ...seg,
        startOffsetSec: start,
        endOffsetSec: end,
      };
    });
  }

  let prevStart = 0;
  return segments.map((seg, idx) => {
    const clampedStart = Math.max(0, Math.min(safeTotal, Number(seg.startOffsetSec) || 0));
    const start = idx === 0 ? clampedStart : Math.max(prevStart, clampedStart);
    prevStart = start;
    const rawEnd = Number(seg.endOffsetSec);
    const end =
      Number.isFinite(rawEnd) && rawEnd > start
        ? Math.min(safeTotal + 5, rawEnd)
        : Math.min(safeTotal + 5, start + Math.max(1, Math.min(12, Math.round(seg.text.length / 14))));
    return {
      ...seg,
      startOffsetSec: Math.round(start * 10) / 10,
      endOffsetSec: Math.round(Math.max(start + 0.5, end) * 10) / 10,
    };
  });
}

async function enrichDeepgramDiarization(params: {
  dgResult: Partial<DiarizationResult>;
  cleanBase64: string;
  safeMime: string;
  knownSpeakers: KnownSpeakerInput[];
}): Promise<Partial<DiarizationResult>> {
  const segs = Array.isArray(params.dgResult.segments) ? params.dgResult.segments : [];
  if (segs.length === 0) return params.dgResult;

  // Group sample quotes per acoustic cluster discovered by Deepgram
  const clusterOrder: string[] = [];
  const clusterSamples = new Map<string, string[]>();
  for (const s of segs) {
    if (!clusterSamples.has(s.speakerId)) {
      clusterOrder.push(s.speakerId);
      clusterSamples.set(s.speakerId, []);
    }
    const list = clusterSamples.get(s.speakerId)!;
    if (list.length < 4) {
      list.push(`[${Math.round(s.startOffsetSec)}s] "${s.text.slice(0, 140)}"`);
    }
  }

  const transcriptLines = segs
    .slice(0, 180)
    .map((s) => `[${s.speakerId} @ ${Math.round(s.startOffsetSec)}s]: ${s.text}`)
    .join('\n');

  const knownLines = params.knownSpeakers
    .slice(0, 12)
    .map(
      (s) =>
        `- id: "${s.id}", label: "${s.name}"${s.voiceProfile ? `, stemprofiel: "${s.voiceProfile}"` : ''}`
    )
    .join('\n');

  const clusterSummary = clusterOrder
    .map((cid) => `${cid}: ${(clusterSamples.get(cid) || []).join(' | ')}`)
    .join('\n');

  // Helper that applies cluster mapping while guaranteeing distinct acoustic clusters never collapse into one speaker
  const applyMapping = (
    mappings: Array<{ clusterId?: string; speakerId?: string; speakerLabel?: string; voiceProfile?: string }> | undefined,
    topic: string | undefined,
    speakerUpdates: SpeakerUpdateOutput[] | undefined
  ): Partial<DiarizationResult> => {
    const usedIds = new Set<string>();
    const existingNums = new Set<number>();
    for (const k of params.knownSpeakers) {
      const m = k.id.match(/^speaker-(\d+)$/i);
      if (m) existingNums.add(Number(m[1]));
    }
    const nextFreshSpeaker = (): { speakerId: string; speakerLabel: string } => {
      let n = 1;
      while (usedIds.has(`speaker-${n}`) || existingNums.has(n)) n++;
      existingNums.add(n);
      return { speakerId: `speaker-${n}`, speakerLabel: `Spreker ${n}` };
    };

    const resolvedMap = new Map<string, { speakerId: string; speakerLabel: string; voiceProfile: string }>();
    const rawMap = new Map<string, { speakerId: string; speakerLabel: string; voiceProfile: string }>();
    if (Array.isArray(mappings)) {
      for (const m of mappings) {
        if (!m?.clusterId) continue;
        rawMap.set(m.clusterId.trim(), {
          speakerId: (m.speakerId || '').trim(),
          speakerLabel: (m.speakerLabel || '').trim(),
          voiceProfile: (m.voiceProfile || '').trim(),
        });
      }
    }

    for (const cid of clusterOrder) {
      const candidate = rawMap.get(cid);
      if (candidate && candidate.speakerId && !usedIds.has(candidate.speakerId)) {
        usedIds.add(candidate.speakerId);
        resolvedMap.set(cid, {
          speakerId: candidate.speakerId,
          speakerLabel: candidate.speakerLabel || candidate.speakerId,
          voiceProfile: candidate.voiceProfile,
        });
      } else if (clusterOrder.length === 1 && candidate?.speakerId) {
        usedIds.add(candidate.speakerId);
        resolvedMap.set(cid, {
          speakerId: candidate.speakerId,
          speakerLabel: candidate.speakerLabel || candidate.speakerId,
          voiceProfile: candidate.voiceProfile,
        });
      } else {
        // Collision guard: prevent collapsing two acoustically distinct Deepgram voices into one speaker!
        const fresh = nextFreshSpeaker();
        usedIds.add(fresh.speakerId);
        resolvedMap.set(cid, {
          speakerId: fresh.speakerId,
          speakerLabel: fresh.speakerLabel,
          voiceProfile: candidate?.voiceProfile || '',
        });
      }
    }

    const mappedSegments = segs.map((seg) => {
      const m = resolvedMap.get(seg.speakerId);
      if (!m) return seg;
      return {
        ...seg,
        speakerId: m.speakerId,
        speakerLabel: m.speakerLabel,
        voiceProfile: m.voiceProfile || seg.voiceProfile,
      };
    });

    // Remap speakerUpdates cluster IDs if model used clusterId instead of final speakerId
    const remappedUpdates = Array.isArray(speakerUpdates)
      ? speakerUpdates.map((u) => {
          const m = resolvedMap.get((u.speakerId || '').trim());
          if (!m) return u;
          return {
            ...u,
            speakerId: m.speakerId,
            speakerLabel: u.speakerLabel || m.speakerLabel,
          };
        })
      : [];

    return {
      ...params.dgResult,
      topic: (topic || '').trim(),
      segments: mappedSegments,
      speakerUpdates: remappedUpdates,
    };
  };

  // Path A: Use Gemini with audio so voice timbre matches knownSpeakers accurately AND populates voiceProfile
  const canUseGeminiAudio =
    hasGeminiKey() &&
    params.cleanBase64.length <= 20_000_000 &&
    FREE_FALLBACK_MODELS.some((m) => !isModelInCooldown(m));

  if (canUseGeminiAudio) {
    try {
      const prompt = [
        'Een akoestische sprekerscheider (Deepgram) heeft de stemmen in deze audio al gescheiden in aparte clusters:',
        clusterSummary,
        knownLines
          ? `Bekende sprekers:\n${knownLines}\nLuister naar de stemklank (man/vrouw, toonhoogte, timbre, spreektempo) van elk cluster. Koppel een cluster ALLEEN aan een bekende spreker als de stemklank duidelijk overeenkomt of als die spreker zichzelf bij naam noemt. Koppel NOOIT twee verschillende clusters aan hetzelfde speakerId! Als een stem nieuw is (niet in de lijst), geef dan een nieuw uniek speakerId (bv. "speaker-2", "speaker-3") en label "Spreker 2" (of de voornaam als die persoon zichzelf voorstelt).`
          : 'Luister naar elk cluster, geef elk cluster een uniek speakerId ("speaker-1", "speaker-2", ...) en label "Spreker 1", "Spreker 2" (of de echte voornaam als iemand zichzelf voorstelt).',
        'Vul voor elk cluster een kort Nederlands voiceProfile in (bv. "mannelijke stem, laag en rustig" of "vrouwelijke stem, helder").',
        'Geef ook een kort onderwerp (2-5 woorden) in topic, en vul speakerUpdates alleen als een spreker expliciet persoonlijke info over zichzelf noemt (partnerName, children, address, hobbies, notes).',
        'Volledig transcript ter referentie:\n' + transcriptLines,
      ].join('\n\n');

      const result = await createInteractionWithFallback({
        system_instruction:
          'Je koppelt vooraf akoestisch gescheiden stemclusters nauwkeurig aan bekende of nieuwe sprekers op basis van echte stemklank in de audio, en extraheert onderwerp en persoonlijke feitjes. Verzin nooit feiten. Antwoord uitsluitend in geldige JSON.',
        input: [
          {
            type: 'audio',
            data: params.cleanBase64,
            mime_type: params.safeMime,
          },
          {
            type: 'text',
            text: prompt,
          },
        ],
        generation_config: {
          thinking_level: 'low',
        },
        store: false,
        response_format: {
          type: 'text',
          mime_type: 'application/json',
          schema: {
            type: 'object',
            properties: {
              topic: { type: 'string' },
              clusterMappings: {
                type: 'array',
                items: {
                  type: 'object',
                  properties: {
                    clusterId: { type: 'string' },
                    speakerId: { type: 'string' },
                    speakerLabel: { type: 'string' },
                    voiceProfile: { type: 'string' },
                  },
                  required: ['clusterId', 'speakerId', 'speakerLabel', 'voiceProfile'],
                },
              },
              speakerUpdates: {
                type: 'array',
                items: {
                  type: 'object',
                  properties: {
                    speakerId: { type: 'string' },
                    speakerLabel: { type: 'string' },
                    partnerName: { type: 'string' },
                    children: { type: 'array', items: { type: 'string' } },
                    address: { type: 'string' },
                    hobbies: { type: 'array', items: { type: 'string' } },
                    notes: { type: 'string' },
                  },
                  required: ['speakerId'],
                },
              },
            },
            required: ['topic', 'clusterMappings'],
          },
        },
      });

      const parsed = JSON.parse(result.interaction.output_text?.trim() || '{}') as {
        topic?: string;
        clusterMappings?: Array<{
          clusterId?: string;
          speakerId?: string;
          speakerLabel?: string;
          voiceProfile?: string;
        }>;
        speakerUpdates?: SpeakerUpdateOutput[];
      };

      return applyMapping(parsed.clusterMappings, parsed.topic, parsed.speakerUpdates);
    } catch (enrichErr) {
      console.warn('[deepgram enrichment] Gemini audio enrichment skipped, trying Groq text:', enrichErr);
    }
  }

  // Path B: Fast text-only enrichment via Groq Llama (keeps Deepgram's acoustic speaker clusters 100% intact!)
  if (hasGroqKey()) {
    try {
      const apiKey = (process.env.GROQ_API_KEY || '').trim();
      recordProviderUsage('groq');
      const chatRes = await fetch('https://api.groq.com/openai/v1/chat/completions', {
        method: 'POST',
        headers: {
          Authorization: `Bearer ${apiKey}`,
          'Content-Type': 'application/json',
        },
        body: JSON.stringify({
          model: 'llama-3.3-70b-versatile',
          temperature: 0.1,
          response_format: { type: 'json_object' },
          messages: [
            {
              role: 'system',
              content:
                'Je verrijkt een akoestisch gescheiden Nederlands/Engels transcript. Verander of voeg geen clusters samen. Bepaal alleen: (1) kort onderwerp (2-5 woorden) in "topic", (2) voor elk cluster alleen een echte voornaam in "speakerLabel" als die spreker zichzelf voorstelt ("ik ben ...", "met ..."), anders behoud "Spreker 1"/"Spreker 2", (3) concrete persoonlijke feitjes die een spreker over zichzelf vertelt in "speakerUpdates". Antwoord uitsluitend in JSON: {"topic": string, "clusterMappings": [{"clusterId": string, "speakerId": string, "speakerLabel": string}], "speakerUpdates": [{"speakerId": string, "speakerLabel": string, "partnerName": string, "children": string[], "address": string, "hobbies": string[], "notes": string}]}.',
            },
            {
              role: 'user',
              content: [
                knownLines ? `Bekende sprekers:\n${knownLines}` : '',
                `Clusters:\n${clusterSummary}`,
                `Transcript:\n${transcriptLines}`,
              ]
                .filter(Boolean)
                .join('\n\n'),
            },
          ],
        }),
        signal: AbortSignal.timeout(25_000),
      });

      captureGroqRateHeaders(chatRes.headers);
      if (chatRes.ok) {
        const chatData = (await chatRes.json()) as {
          choices?: Array<{ message?: { content?: string } }>;
        };
        const parsed = JSON.parse(chatData.choices?.[0]?.message?.content?.trim() || '{}') as {
          topic?: string;
          clusterMappings?: Array<{ clusterId?: string; speakerId?: string; speakerLabel?: string }>;
          speakerUpdates?: SpeakerUpdateOutput[];
        };
        return applyMapping(parsed.clusterMappings, parsed.topic, parsed.speakerUpdates);
      }
    } catch (groqEnrichErr) {
      console.warn('[deepgram enrichment] Groq text enrichment failed:', groqEnrichErr);
    }
  }

  return params.dgResult;
}

async function transcribeWithGroq(params: {
  cleanBase64: string;
  safeMime: string;
  totalDur: number;
  languageHint: string;
  diarize: boolean;
  knownSpeakers: KnownSpeakerInput[];
}): Promise<Partial<DiarizationResult>> {
  const apiKey = (process.env.GROQ_API_KEY || '').trim();
  if (!apiKey) throw new Error('GROQ_API_KEY missing');

  const audioBuffer = Buffer.from(params.cleanBase64, 'base64');
  if (audioBuffer.byteLength > 25 * 1024 * 1024) {
    throw new Error('Groq 413: audio groter dan 25 MB limiet');
  }

  const ext = mimeToExtension(params.safeMime);
  const form = new FormData();
  form.append('file', new Blob([audioBuffer], { type: params.safeMime }), `audio.${ext}`);
  form.append('model', 'whisper-large-v3-turbo');
  form.append('response_format', 'verbose_json');
  form.append('temperature', '0');
  if (params.languageHint === 'nl' || params.languageHint === 'en') {
    form.append('language', params.languageHint);
  }
  if (params.languageHint === 'nl') {
    form.append(
      'prompt',
      'Nederlands gesprek. Transcribeer alleen echte gesproken zinnen; negeer achtergrondgeluid, muziek en stilte.'
    );
  }

  recordProviderUsage('groq');
  const sttRes = await fetch('https://api.groq.com/openai/v1/audio/transcriptions', {
    method: 'POST',
    headers: {
      Authorization: `Bearer ${apiKey}`,
    },
    body: form,
    signal: AbortSignal.timeout(120_000),
  });
  captureGroqRateHeaders(sttRes.headers);

  if (!sttRes.ok) {
    const errText = await sttRes.text().catch(() => '');
    if (sttRes.status === 429 && /day|daily|rpd|tpd/i.test(errText)) {
      markProviderExhausted('groq');
    }
    throw new Error(`Groq Whisper ${sttRes.status}: ${errText.slice(0, 220)}`);
  }

  const sttData = (await sttRes.json()) as {
    text?: string;
    language?: string;
    segments?: Array<{ start?: number; end?: number; text?: string; no_speech_prob?: number }>;
  };

  const isNoiseOrHallucination = (txt: string, noSpeechProb?: number): boolean => {
    if (typeof noSpeechProb === 'number' && noSpeechProb > 0.78) return true;
    const norm = txt.trim().toLowerCase();
    if (!norm) return true;
    if (/^[\[(].*(muziek|geluid|applaus|gelach|stilte|music|applause|laughter|noise).*[\])]$/i.test(norm)) {
      return true;
    }
    if (
      norm.includes('ondertiteling') ||
      norm.includes('subtitles by') ||
      norm.includes('amara.org') ||
      norm === 'muziek' ||
      norm === 'muziek.' ||
      norm === 'bedankt voor het kijken!' ||
      norm === 'bedankt voor het kijken.'
    ) {
      return true;
    }
    return false;
  };

  const detectedLang = (sttData.language || params.languageHint || 'nl').trim();
  const rawSegments = Array.isArray(sttData.segments)
    ? sttData.segments
        .map((s) => ({
          start: Math.max(0, Math.round(Number(s.start) || 0)),
          end: Math.max(1, Math.round(Number(s.end) || (Number(s.start) || 0) + 2)),
          text: (s.text || '').trim(),
          noSpeechProb: s.no_speech_prob,
        }))
        .filter((s) => !isNoiseOrHallucination(s.text, s.noSpeechProb))
    : [];
  const rawText = rawSegments.length > 0
    ? rawSegments.map((s) => s.text).join(' ').trim()
    : isNoiseOrHallucination(sttData.text || '')
      ? ''
      : (sttData.text || '').trim();

  if (!rawText && rawSegments.length === 0) {
    return {
      isSpeechDetected: false,
      language: detectedLang,
      topic: '',
      segments: [],
    };
  }

  const baseSegments: DiarizedSegmentOutput[] =
    rawSegments.length > 0
      ? rawSegments.map((s) => ({
          speakerId: 'speaker-1',
          speakerLabel: 'Spreker 1',
          voiceProfile: '',
          startOffsetSec: s.start,
          endOffsetSec: Math.max(s.start + 1, s.end),
          text: s.text,
        }))
      : [
          {
            speakerId: 'speaker-1',
            speakerLabel: 'Spreker 1',
            voiceProfile: '',
            startOffsetSec: 0,
            endOffsetSec: Math.max(1, params.totalDur),
            text: rawText,
          },
        ];

  if (!params.diarize || baseSegments.length === 0) {
    return {
      isSpeechDetected: true,
      language: detectedLang,
      topic: '',
      segments: baseSegments,
    };
  }

  // Try post-processing Whisper segments with Llama 3.3 70B on Groq to infer conversational turns + topic
  try {
    const timelineText = baseSegments
      .slice(0, 240)
      .map((s, idx) => `[${idx}] (${s.startOffsetSec}s-${s.endOffsetSec}s): ${s.text}`)
      .join('\n');
    const knownNames = params.knownSpeakers
      .slice(0, 12)
      .map((s) => `- id: "${s.id}", naam: "${s.name}"`)
      .join('\n');

    recordProviderUsage('groq');
    const chatRes = await fetch('https://api.groq.com/openai/v1/chat/completions', {
      method: 'POST',
      headers: {
        Authorization: `Bearer ${apiKey}`,
        'Content-Type': 'application/json',
      },
      body: JSON.stringify({
        model: 'llama-3.3-70b-versatile',
        temperature: 0.1,
        response_format: { type: 'json_object' },
        messages: [
          {
            role: 'system',
            content:
              'Je splitst getranscribeerde Nederlandse/Engelse spraaksegmenten nauwkeurig op in aparte sprekerbeurten (speaker-1, speaker-2, speaker-3, ...) op basis van vraag-antwoordpatronen, reacties ("ja", "nee", "echt?", "oké"), onderwerpwisselingen en dialoogcontext. Als binnen ÉÉN segment twee verschillende personen spreken, mag je dat segment in meerdere turns met dezelfde index en de letterlijk gesplitste tekst opsplitsen (verzin nooit woorden, behoud de exacte woorden). Zet NIET alles op Spreker 1 als het een gesprek tussen meerdere mensen is. Als een spreker zichzelf voorstelt ("ik ben Stijn", "met Brecht", "ik heet Lisa"), gebruik dan die echte voornaam als speakerLabel voor alle beurten van die spreker. Als een spreker persoonlijke feitjes over ZICHZELF vertelt (partner/vrouw/man, kinderen, adres, hobby\'s, notities), zet die in speakerUpdates. Antwoord uitsluitend in geldige JSON: {"topic": string, "turns": [{"index": number, "speakerId": string, "speakerLabel": string, "text": string}], "speakerUpdates": [{"speakerId": string, "speakerLabel": string, "partnerName": string, "children": string[], "address": string, "hobbies": string[], "notes": string}]}.',
          },
          {
            role: 'user',
            content: [
              knownNames
                ? `Bekende sprekers:\n${knownNames}\nGebruik alleen een bekend speakerId als de context dat ondersteunt; gebruik voor een tweede/andere gesprekspartner een apart speakerId ("speaker-2", "speaker-3", ...).`
                : 'Label sprekers consequent als "Spreker 1" (speaker-1), "Spreker 2" (speaker-2), enz. Als iemand zichzelf voorstelt ("ik ben ...", "met ..."), gebruik dan die echte naam als speakerLabel.',
              'Geef ook een kort onderwerp (2-5 woorden) in "topic". Laat speakerUpdates leeg ([]) als er geen persoonlijke feitjes over een spreker verteld worden.',
              'Segmenten:',
              timelineText,
            ].join('\n\n'),
          },
        ],
      }),
      signal: AbortSignal.timeout(45_000),
    });

    captureGroqRateHeaders(chatRes.headers);
    if (chatRes.ok) {
      const chatData = (await chatRes.json()) as {
        choices?: Array<{ message?: { content?: string } }>;
      };
      const content = chatData.choices?.[0]?.message?.content?.trim() || '{}';
      const parsedChat = JSON.parse(content) as {
        topic?: string;
        turns?: Array<{ index?: number; speakerId?: string; speakerLabel?: string; text?: string }>;
        speakerUpdates?: SpeakerUpdateOutput[];
      };

      const turnsByIdx = new Map<number, Array<{ speakerId: string; speakerLabel: string; text?: string }>>();
      if (Array.isArray(parsedChat.turns)) {
        for (const t of parsedChat.turns) {
          if (typeof t.index === 'number' && t.speakerLabel?.trim()) {
            const list = turnsByIdx.get(t.index) || [];
            list.push({
              speakerId: (t.speakerId || 'speaker-1').trim(),
              speakerLabel: t.speakerLabel.trim(),
              text: typeof t.text === 'string' && t.text.trim() ? t.text.trim() : undefined,
            });
            turnsByIdx.set(t.index, list);
          }
        }
      }

      const labeledSegments: DiarizedSegmentOutput[] = [];
      baseSegments.forEach((seg, idx) => {
        const mappedList = turnsByIdx.get(idx);
        if (!mappedList || mappedList.length === 0) {
          labeledSegments.push(seg);
          return;
        }
        if (mappedList.length === 1) {
          const single = mappedList[0];
          labeledSegments.push({
            ...seg,
            speakerId: single.speakerId,
            speakerLabel: single.speakerLabel,
            text: single.text || seg.text,
          });
          return;
        }
        // Multiple speaker turns split out of a single Whisper segment: interpolate timestamps proportionally
        const segDur = Math.max(1, seg.endOffsetSec - seg.startOffsetSec);
        const weights = mappedList.map((t) => Math.max(8, (t.text || '').length));
        const totalW = weights.reduce((acc, w) => acc + w, 0) || 1;
        let cursor = seg.startOffsetSec;
        mappedList.forEach((turn, tIdx) => {
          const pieceDur = (weights[tIdx] / totalW) * segDur;
          const start = Math.round(cursor * 10) / 10;
          cursor += pieceDur;
          const end = Math.max(start + 0.5, Math.round(cursor * 10) / 10);
          labeledSegments.push({
            ...seg,
            speakerId: turn.speakerId,
            speakerLabel: turn.speakerLabel,
            startOffsetSec: start,
            endOffsetSec: end,
            text: turn.text || seg.text,
          });
        });
      });

      return {
        isSpeechDetected: true,
        language: detectedLang,
        topic: typeof parsedChat.topic === 'string' ? parsedChat.topic.trim() : '',
        segments: labeledSegments,
        speakerUpdates: Array.isArray(parsedChat.speakerUpdates) ? parsedChat.speakerUpdates : [],
      };
    }
  } catch (diarizeErr) {
    console.warn('[groq llama diarization fallback] using plain whisper segments:', diarizeErr);
  }

  return {
    isSpeechDetected: true,
    language: detectedLang,
    topic: '',
    segments: baseSegments,
  };
}

async function summarizeDayWithGroq(params: {
  dateLabel: string;
  formattedTranscript: string;
}): Promise<{
  title: string;
  summary: string;
  keyPoints: string[];
  actionItems: string[];
  topics: string[];
}> {
  const apiKey = (process.env.GROQ_API_KEY || '').trim();
  if (!apiKey) throw new Error('GROQ_API_KEY missing');

  recordProviderUsage('groq');
  const res = await fetch('https://api.groq.com/openai/v1/chat/completions', {
    method: 'POST',
    headers: {
      Authorization: `Bearer ${apiKey}`,
      'Content-Type': 'application/json',
    },
    body: JSON.stringify({
      model: 'llama-3.3-70b-versatile',
      temperature: 0.2,
      response_format: { type: 'json_object' },
      messages: [
        {
          role: 'system',
          content:
            'Je maakt heldere, beknopte Nederlandse dagoverzichten van opgenomen gesprekken. Gebruik uitsluitend feiten uit het transcript. Antwoord uitsluitend in geldige JSON met velden: {"title": string, "summary": string, "keyPoints": string[], "actionItems": string[], "topics": string[]}.',
        },
        {
          role: 'user',
          content: `Maak een dagoverzicht voor ${params.dateLabel || 'vandaag'} op basis van dit transcript:\n\n${params.formattedTranscript}`,
        },
      ],
    }),
    signal: AbortSignal.timeout(60_000),
  });

  captureGroqRateHeaders(res.headers);
  if (!res.ok) {
    const errText = await res.text().catch(() => '');
    throw new Error(`Groq summary ${res.status}: ${errText.slice(0, 220)}`);
  }

  const data = (await res.json()) as {
    choices?: Array<{ message?: { content?: string } }>;
  };
  const parsed = JSON.parse(data.choices?.[0]?.message?.content?.trim() || '{}') as {
    title?: string;
    summary?: string;
    keyPoints?: string[];
    actionItems?: string[];
    topics?: string[];
  };

  return {
    title: parsed.title || `Dagoverzicht ${params.dateLabel || ''}`.trim(),
    summary: parsed.summary || '',
    keyPoints: Array.isArray(parsed.keyPoints) ? parsed.keyPoints : [],
    actionItems: Array.isArray(parsed.actionItems) ? parsed.actionItems : [],
    topics: Array.isArray(parsed.topics) ? parsed.topics : [],
  };
}

// Never cache or index audio/transcript API payloads
app.use('/api', (_req, res, next) => {
  res.setHeader('Cache-Control', 'no-store, private');
  res.setHeader('Pragma', 'no-cache');
  res.setHeader('X-Robots-Tag', 'noindex, nofollow');
  res.setHeader('X-Content-Type-Options', 'nosniff');
  next();
});

function readPackageVersion(): string {
  try {
    const pkgPath = path.resolve(process.cwd(), 'package.json');
    const raw = fs.readFileSync(pkgPath, 'utf8');
    const parsed = JSON.parse(raw) as { version?: string };
    return parsed.version || '1.0.0';
  } catch {
    return '1.0.0';
  }
}

function isSafeHttpsUrl(raw?: string): string {
  if (!raw) return '';
  try {
    const parsed = new URL(raw.trim());
    if (parsed.protocol !== 'https:') return '';
    return parsed.toString();
  } catch {
    return '';
  }
}

app.get('/api/health', async (req, res) => {
  const forceRefresh = req.query.refresh === '1' || req.query.refresh === 'true';
  await refreshLiveProviderQuotas(forceRefresh);
  res.json({
    ok: true,
    providers: {
      gemini: hasGeminiKey(),
      deepgram: hasDeepgramKey(),
      groq: hasGroqKey(),
    },
    quotas: getQuotaSnapshot(),
  });
});

app.get('/api/usage', async (req, res) => {
  const forceRefresh = req.query.refresh === '1' || req.query.refresh === 'true';
  await refreshLiveProviderQuotas(forceRefresh);
  res.json({
    ok: true,
    quotas: getQuotaSnapshot(),
  });
});

app.get('/api/app-version', async (_req, res) => {
  const webVersion = readPackageVersion();
  const directApkUrl = isSafeHttpsUrl(process.env.LATEST_APK_URL);
  const directCode = Number(process.env.LATEST_VERSION_CODE || 0);
  const directName = (process.env.LATEST_VERSION_NAME || '').trim();

  if (directApkUrl && directCode > 0) {
    res.json({
      webVersion,
      versionCode: directCode,
      versionName: directName || `1.0.${directCode}`,
      apkUrl: directApkUrl,
      notes: 'Nieuwe versie beschikbaar.',
      privacy: {
        storeDisabled: true,
        noServerCaching: true,
      },
    });
    return;
  }

  const githubRepo = (process.env.GITHUB_REPO || '').trim();
  if (/^[A-Za-z0-9_.-]+\/[A-Za-z0-9_.-]+$/.test(githubRepo)) {
    try {
      const feedUrl = `https://github.com/${githubRepo}/releases/download/latest/latest.json`;
      const upstream = await fetch(feedUrl, {
        headers: { Accept: 'application/json', 'User-Agent': 'daglog-server' },
        signal: AbortSignal.timeout(6000),
      });
      if (upstream.ok) {
        const data = (await upstream.json()) as {
          versionCode?: number;
          versionName?: string;
          apkFileName?: string;
          apkUrl?: string;
          notes?: string;
          builtAt?: string;
        };
        const safeApk =
          isSafeHttpsUrl(data.apkUrl) ||
          `https://github.com/${githubRepo}/releases/download/latest/daglog-latest.apk`;
        if (Number(data.versionCode) > 0) {
          res.json({
            webVersion,
            versionCode: Number(data.versionCode),
            versionName: (data.versionName || `2.0.${data.versionCode}`).trim(),
            apkFileName: (data.apkFileName || '').trim(),
            apkUrl: safeApk,
            notes: (data.notes || 'Nieuwe versie beschikbaar.').slice(0, 300),
            builtAt: data.builtAt || '',
            privacy: {
              storeDisabled: true,
              noServerCaching: true,
            },
          });
          return;
        }
      }
    } catch {
      // Return fallback metadata below without crashing
    }
  }

  res.json({
    webVersion,
    versionCode: 0,
    versionName: webVersion,
    apkUrl: '',
    notes: '',
    privacy: {
      storeDisabled: true,
      noServerCaching: true,
    },
  });
});

let lastLiveIdentifyAtMs = 0;
const LIVE_IDENTIFY_COOLDOWN_MS = 4_000;

app.post('/api/identify-speaker', async (req, res) => {
  try {
    const nowMs = Date.now();
    if (nowMs - lastLiveIdentifyAtMs < LIVE_IDENTIFY_COOLDOWN_MS) {
      res.json({
        skippedCooldown: true,
        isSpeechDetected: false,
        speakerId: '',
        speakerLabel: '',
        voiceProfile: '',
        confidence: 'laag',
      });
      return;
    }

    const {
      audioBase64,
      mimeType,
      knownSpeakers = [],
      previousSpeakerId = '',
      previousSpeakerLabel = '',
    } = req.body as {
      audioBase64?: string;
      mimeType?: string;
      knownSpeakers?: KnownSpeakerInput[];
      previousSpeakerId?: string;
      previousSpeakerLabel?: string;
    };

    if (!Array.isArray(knownSpeakers) || knownSpeakers.length === 0) {
      res.json({
        isSpeechDetected: false,
        speakerId: '',
        speakerLabel: '',
        voiceProfile: '',
        confidence: 'laag',
      });
      return;
    }

    if (!audioBase64 || typeof audioBase64 !== 'string') {
      res.status(400).json({ error: 'Geen audiodata ontvangen.' });
      return;
    }

    const safeMime = normalizeMimeType(mimeType);
    const cleanBase64 = audioBase64.includes(',') ? audioBase64.split(',')[1] : audioBase64;
    if (cleanBase64.length < 120) {
      res.json({
        isSpeechDetected: false,
        speakerId: '',
        speakerLabel: '',
        voiceProfile: '',
        confidence: 'laag',
      });
      return;
    }

    if (safeMime === 'audio/wav') {
      const wavBuf = Buffer.from(cleanBase64, 'base64');
      if (wavBuf.length > 44 && wavBuf.toString('ascii', 0, 4) === 'RIFF') {
        let maxAbs = 0;
        let activeCount = 0;
        const totalSamples = Math.floor((wavBuf.length - 44) / 2);
        for (let i = 44; i + 1 < wavBuf.length; i += 2) {
          const sample = wavBuf.readInt16LE(i);
          const mag = sample < 0 ? -sample : sample;
          if (mag > maxAbs) maxAbs = mag;
          if (mag >= 320) activeCount++;
        }
        if (maxAbs < 350 || totalSamples === 0 || activeCount / totalSamples < 0.015) {
          res.json({
            isSpeechDetected: false,
            speakerId: '',
            speakerLabel: '',
            voiceProfile: '',
            confidence: 'laag',
          });
          return;
        }
      }
    }

    if (!hasGeminiKey()) {
      if (hasGroqKey() || hasDeepgramKey()) {
        res.json({
          isSpeechDetected: true,
          speakerId: 'unknown',
          speakerLabel: 'Spraak gedetecteerd',
          voiceProfile: '',
          confidence: 'laag',
        });
        return;
      }
      res.status(500).json({ error: 'Geen GEMINI_API_KEY geconfigureerd op de server.' });
      return;
    }

    lastLiveIdentifyAtMs = nowMs;

    const cleanKnown = knownSpeakers.slice(0, 14);
    const speakerContext = cleanKnown
      .map(
        (s) =>
          `- id: "${s.id}", naam: "${s.name}"${
            s.voiceProfile ? `, stemprofiel: "${s.voiceProfile}"` : ', stemprofiel: (nog onbekend)'
          }`
      )
      .join('\n');

    const prevHint =
      previousSpeakerLabel && previousSpeakerLabel.trim()
        ? `Vorige getoonde spreker: "${previousSpeakerLabel.trim()}"${previousSpeakerId ? ` (id: "${previousSpeakerId.trim()}")` : ''}. Controleer extra kritisch of de stem NU op het einde echt bij dezelfde persoon hoort of dat een ANDERE spreker aan het woord is.`
        : '';

    const { interaction } = await createInteractionWithFallback({
      system_instruction:
        'Je bent een uiterst strenge live stemherkenner voor Nederlandse en Engelse spraak. Herken NOOIT een spreker bij stilte of ruis, en wijs stemmen alleen aan een bekende spreker toe als geslacht, toonhoogte en klankkleur echt passen. Antwoord uitsluitend in geldige JSON.',
      input: [
        {
          type: 'audio',
          data: cleanBase64,
          mime_type: safeMime,
        },
        {
          type: 'text',
          text: [
            'Luister alleen naar echte menselijke spraak op het LAATSTE sprekende deel van dit korte fragment.',
            prevHint,
            '',
            'Bekende sprekers:',
            speakerContext,
            '',
            'Strikte regels:',
            '1. Als je geen duidelijk verstaanbare woorden hoort (stilte, ruis, gekraak, brom), zet isSpeechDetected=false, speakerId="", speakerLabel="", voiceProfile="", confidence="laag".',
            '2. Als er wel spraak is maar de stemklank (geslacht, toonhoogte, timbre) duidelijk verschilt van de bekende profielen — of als een nieuwe spreker heeft overgenomen die niet in de lijst past — zet speakerId="unknown", speakerLabel="Onbekende spreker" en BLIJF NOOIT hangen op de vorige spreker.',
            '3. Kies alleen een speakerId uit de lijst als de stem hoorbaar overeenkomt met dat profiel (of noem de naam als de spreker zichzelf expliciet voorstelt).',
            '4. Beschrijf in voiceProfile kort en objectief de werkelijk gehoorde stemklank in 3-6 woorden.',
          ]
            .filter(Boolean)
            .join('\n'),
        },
      ],
      generation_config: {
        thinking_level: 'low',
      },
      store: false,
      response_format: {
        type: 'text',
        mime_type: 'application/json',
        schema: {
          type: 'object',
          properties: {
            isSpeechDetected: { type: 'boolean' },
            speakerId: { type: 'string' },
            speakerLabel: { type: 'string' },
            voiceProfile: { type: 'string' },
            confidence: { type: 'string', enum: ['hoog', 'gemiddeld', 'laag'] },
          },
          required: ['isSpeechDetected', 'speakerId', 'speakerLabel', 'voiceProfile', 'confidence'],
        },
      },
    });

    const parsed = JSON.parse(interaction.output_text?.trim() || '{}') as {
      isSpeechDetected?: boolean;
      speakerId?: string;
      speakerLabel?: string;
      voiceProfile?: string;
      confidence?: string;
    };

    const isSpeech = Boolean(parsed.isSpeechDetected);
    let outId = (parsed.speakerId || '').trim();
    let outLabel = (parsed.speakerLabel || '').trim();
    const outVoice = (parsed.voiceProfile || '').trim();
    const outConf =
      parsed.confidence === 'hoog' || parsed.confidence === 'gemiddeld' || parsed.confidence === 'laag'
        ? parsed.confidence
        : 'gemiddeld';

    if (!isSpeech) {
      res.json({
        isSpeechDetected: false,
        speakerId: '',
        speakerLabel: '',
        voiceProfile: '',
        confidence: 'laag',
      });
      return;
    }

    // Reconcile returned ID/label cleanly against knownSpeakers
    const byId = cleanKnown.find((s) => s.id.toLowerCase() === outId.toLowerCase());
    const byName = !byId
      ? cleanKnown.find(
          (s) =>
            s.name.trim().toLowerCase() === outLabel.toLowerCase() ||
            s.name.trim().toLowerCase() === outId.toLowerCase()
        )
      : undefined;
    const matched = byId || byName;
    if (matched) {
      outId = matched.id;
      outLabel = matched.name;
    } else if (!outId || outId.toLowerCase() !== 'unknown') {
      if (/onbekend|unknown/i.test(outLabel) || !outLabel) {
        outId = 'unknown';
        outLabel = 'Onbekende spreker';
      } else {
        outId = 'unknown';
      }
    } else {
      outId = 'unknown';
      if (!outLabel) outLabel = 'Onbekende spreker';
    }

    res.json({
      isSpeechDetected: true,
      speakerId: outId,
      speakerLabel: outLabel,
      voiceProfile: outVoice,
      confidence: outConf,
    });
  } catch (err) {
    console.error('[identify-speaker error]', err);
    const info = extractGeminiError(err);
    res.status(info.status).json({
      error: info.message,
      rateLimited: info.status === 429,
      retryAfterSec: info.retryAfterSec ?? 35,
    });
  }
});

app.post('/api/transcribe', async (req, res) => {
  try {
    const {
      audioBase64,
      mimeType,
      knownSpeakers = [],
      durationSec = 0,
      languageHint = 'nl',
      diarize = true,
    } = req.body as {
      audioBase64?: string;
      mimeType?: string;
      knownSpeakers?: KnownSpeakerInput[];
      durationSec?: number;
      languageHint?: string;
      diarize?: boolean;
    };

    if (!audioBase64 || typeof audioBase64 !== 'string') {
      res.status(400).json({ error: 'Geen audiodata ontvangen.' });
      return;
    }

    if (!hasGeminiKey() && !hasDeepgramKey() && !hasGroqKey()) {
      res.status(500).json({
        error:
          'Geen API-sleutel geconfigureerd op de server. Stel GEMINI_API_KEY, DEEPGRAM_API_KEY of GROQ_API_KEY in via Settings > Secrets.',
      });
      return;
    }

    const safeMime = normalizeMimeType(mimeType);
    const cleanBase64 = audioBase64.includes(',') ? audioBase64.split(',')[1] : audioBase64;

    if (cleanBase64.length < 120) {
      res.json({
        isSpeechDetected: false,
        language: languageHint,
        topic: '',
        segments: [],
        mode: diarize ? 'diarized' : 'verbatim',
      });
      return;
    }

    const totalDur = Math.max(1, Math.round(durationSec || 1));
    const langLabel =
      languageHint === 'auto'
        ? 'de gesproken taal'
        : languageHint === 'nl'
        ? 'Nederlands'
        : languageHint === 'en'
        ? 'Engels'
        : languageHint;

    const knownSpeakerLines =
      Array.isArray(knownSpeakers) && knownSpeakers.length > 0
        ? knownSpeakers
            .slice(0, 12)
            .map(
              (s) =>
                `- id: "${s.id}", label: "${s.name}"${s.voiceProfile ? `, stemprofiel: "${s.voiceProfile}"` : ''}`
            )
            .join('\n')
        : '';

    const systemInstruction = diarize
      ? [
          'Je bent een gespecialiseerde Nederlandse audio-transcribent en nauwkeurige sprekerdiarisator.',
          'Analyseer continu toonhoogte (laag/midden/hoog), stemklank/timbre (warm, scherp, helder, hees), spreektempo, accent, woordkeuze en microfoonafstand (dichtbij/veraf) om alle stemmen zo scherp mogelijk van elkaar te onderscheiden.',
          'Start bij ELKE stemwisseling — ook bij korte reacties zoals "ja", "klopt", "oké", "precies" of onderbrekingen — een nieuw object in segments.',
          'Geef voor elke nieuwe stem een duidelijk en consistent label: "Spreker 1" (id: "speaker-1"), "Spreker 2" (id: "speaker-2"), "Spreker 3" (id: "speaker-3"), enz. — MAAR als een spreker zichzelf voorstelt of bij naam noemt in het gesprek (bijv. "ik ben Stijn", "ik heet Lisa", "met Brecht", "dit is Marc", "mijn naam is ..."), vervang dat generieke label dan direct door die echte voornaam (met hoofdletter) voor ALLE beurten van die stem.',
          'Gebruik NOOIT de naam van een derde persoon waarover alleen gepraat wordt ("Jan belde gisteren"); gebruik alleen een naam wanneer een spreker zichzelf duidelijk benoemt of voorstelt.',
          'Vul voor elke spreker het veld voiceProfile met een korte Nederlandse omschrijving (bijv. "mannelijke stem, laag en rustig" of "vrouwelijke stem, helder en vlot") zodat diezelfde persoon in latere fragmenten herkend blijft.',
          'Als een spreker persoonlijke details over zichzelf vertelt (naam van vrouw/man/partner in partnerName, namen van kinderen in children, adres/woonplaats in address, hobby\'s/interesses in hobbies, of overige info zoals beroep/huisdier/verjaardag in notes), leg die dan vast in speakerUpdates bij het juiste speakerId. Verzin NOOIT iets dat niet letterlijk of duidelijk door die spreker over zichzelf is gezegd; laat speakerUpdates leeg ([]) als er niets persoonlijks genoemd wordt.',
          'Houd binnen het hele audiofragment EXACT hetzelfde speakerId en speakerLabel aan wanneer een eerdere spreker terugkomt.',
          'Voeg meerdere sprekers NOOIT samen tot één blok wanneer je hoort dat een andere persoon spreekt.',
          'Verzin NOOIT tekst. Als er alleen stilte, ruis of muziek zonder verstaanbare spraak is, zet isSpeechDetected op false en segments op [].',
          'Antwoord uitsluitend in geldige JSON volgens het schema.',
        ].join(' ')
      : [
          'Je bent een nauwkeurige audio-transcribent.',
          'Transcribeer alleen wat daadwerkelijk gezegd wordt en verzin nooit tekst.',
          'Als er geen duidelijke spraak is, zet isSpeechDetected op false en segments op [].',
          'Antwoord uitsluitend in geldige JSON volgens het schema.',
        ].join(' ');

    const userPrompt = diarize
      ? [
          `Transcribeer deze opname (${totalDur} seconden) woordelijk in ${langLabel}.`,
          knownSpeakerLines
            ? `Bekende sprekers (hergebruik hun id en label UITSLUITEND wanneer de echte stemklank — geslacht, toonhoogte, timbre — duidelijk overeenkomt):\n${knownSpeakerLines}\nBELANGRIJK: Als je een ANDERE stem hoort (ander geslacht, andere toonhoogte, andere klank of microfoonafstand), zet die NOOIT op een bestaande bekende spreker! Maak direct een nieuw speakerId aan ("speaker-2", "speaker-3", ...) met label "Spreker 2", "Spreker 3" (of de voornaam als die persoon zichzelf voorstelt).`
            : 'Label de stemmen consequent als "Spreker 1" (speaker-1), "Spreker 2" (speaker-2), enz. Als iemand zichzelf voorstelt of benoemt in het gesprek ("ik ben ...", "met ...", "ik heet ..."), gebruik dan meteen die echte voornaam als speakerLabel.',
          'Let extra scherp op stemwisselingen bij vragen en antwoorden, overgangen en korte tussenwerpsels. Maak voor elke beurt een apart segment met strikt oplopende startOffsetSec en endOffsetSec (in seconden vanaf 0 tot de totale duur, nooit terugspringend in de tijd).',
          'Vul bij elk nieuw gevonden sprekerprofiel het veld voiceProfile in (geschatte stemhoogte, klank en tempo in 3-6 woorden).',
          'Voeg indien zinvol een kort onderwerp (2-5 woorden) toe in het veld topic. Vul speakerUpdates aan met persoonlijke feitjes (partner, kinderen, adres, hobby\'s, notities) als een spreker die over zichzelf vertelt.',
        ].join('\n\n')
      : `Transcribeer deze opname (${totalDur} seconden) woordelijk in ${langLabel} in één segment met speakerId "speaker-1" en speakerLabel "Spreker 1" (of de voornaam als de spreker zichzelf expliciet voorstelt).`;

    let parsed: Partial<DiarizationResult> | null = null;
    let usedModel = '';
    let usedFallback = false;
    let lastProviderError: unknown = null;

    // 1. Prefer Deepgram Nova-2 neural acoustic diarization first when diarize is enabled
    //    because it provides word-level neural voice separation + exact monotonic timestamps.
    if (diarize && hasDeepgramKey()) {
      try {
        const dgRaw = await transcribeWithDeepgram({
          cleanBase64,
          safeMime,
          totalDur,
          languageHint,
          diarize,
        });
        parsed =
          dgRaw.isSpeechDetected && Array.isArray(dgRaw.segments) && dgRaw.segments.length > 0
            ? await enrichDeepgramDiarization({
                dgResult: dgRaw,
                cleanBase64,
                safeMime,
                knownSpeakers: Array.isArray(knownSpeakers) ? knownSpeakers : [],
              })
            : dgRaw;
        usedModel = 'deepgram-nova-2';
        usedFallback = false;
      } catch (dgPrimaryErr) {
        lastProviderError = dgPrimaryErr;
        console.warn('[transcription] Deepgram primary failed — falling back to Gemini/Groq:', dgPrimaryErr);
      }
    }

    if (!parsed && hasGeminiKey()) {
      try {
        const result = await createInteractionWithFallback({
          system_instruction: systemInstruction,
          input: [
            {
              type: 'audio',
              data: cleanBase64,
              mime_type: safeMime,
            },
            {
              type: 'text',
              text: userPrompt,
            },
          ],
          generation_config: {
            thinking_level: diarize ? 'medium' : 'low',
          },
          store: false,
          response_format: {
            type: 'text',
            mime_type: 'application/json',
            schema: {
              type: 'object',
              properties: {
                isSpeechDetected: { type: 'boolean' },
                language: { type: 'string' },
                topic: { type: 'string' },
                segments: {
                  type: 'array',
                  items: {
                    type: 'object',
                    properties: {
                      speakerId: { type: 'string' },
                      speakerLabel: { type: 'string' },
                      voiceProfile: { type: 'string' },
                      startOffsetSec: { type: 'number' },
                      endOffsetSec: { type: 'number' },
                      text: { type: 'string' },
                    },
                    required: ['speakerId', 'speakerLabel', 'startOffsetSec', 'endOffsetSec', 'text'],
                  },
                },
                speakerUpdates: {
                  type: 'array',
                  items: {
                    type: 'object',
                    properties: {
                      speakerId: { type: 'string' },
                      speakerLabel: { type: 'string' },
                      partnerName: { type: 'string' },
                      children: { type: 'array', items: { type: 'string' } },
                      address: { type: 'string' },
                      hobbies: { type: 'array', items: { type: 'string' } },
                      notes: { type: 'string' },
                    },
                    required: ['speakerId'],
                  },
                },
              },
              required: ['isSpeechDetected', 'language', 'topic', 'segments'],
            },
          },
        });
        usedModel = result.usedModel;
        usedFallback = result.usedFallback || (diarize && hasDeepgramKey());
        parsed = JSON.parse(result.interaction.output_text?.trim() || '{}') as Partial<DiarizationResult>;
      } catch (primaryCascadeErr) {
        lastProviderError = primaryCascadeErr;
        if (!isRetryableModelError(primaryCascadeErr)) {
          throw primaryCascadeErr;
        }
        if (!isModelInCooldown(TRANSCRIBE_AUDIO_MODEL)) {
          console.warn(
            `[gemini fallback] General models exhausted — trying ${TRANSCRIBE_AUDIO_MODEL} (v1beta)`
          );
          try {
            const audioPrompt = diarize
              ? `Transcribeer deze audio woordelijk in ${langLabel}. Zet bij elke stemwisseling de spreker ervoor als "[Spreker 1]: tekst" en "[Spreker 2]: tekst". Als er geen spraak is, antwoord uitsluitend [GEEN_SPRAAK].`
              : `Transcribeer deze audio woordelijk in ${langLabel}. Als er geen spraak is, antwoord uitsluitend [GEEN_SPRAAK].`;
            recordProviderUsage('gemini');
            const audioInteraction = (await audioAi.interactions.create({
              model: TRANSCRIBE_AUDIO_MODEL,
              input: [
                {
                  type: 'audio',
                  data: cleanBase64,
                  mime_type: safeMime,
                },
                {
                  type: 'text',
                  text: audioPrompt,
                },
              ],
              store: false,
            } as never)) as { output_text?: string };
            const fallbackSegments = parseTranscribeModelText(
              audioInteraction.output_text || '',
              totalDur,
              Array.isArray(knownSpeakers) ? knownSpeakers : []
            );
            usedModel = TRANSCRIBE_AUDIO_MODEL;
            usedFallback = true;
            parsed = {
              isSpeechDetected: fallbackSegments.length > 0,
              language: languageHint,
              topic: '',
              segments: fallbackSegments,
            };
          } catch (audioErr) {
            lastProviderError = audioErr;
            const info = extractGeminiError(audioErr);
            markModelCooldown(TRANSCRIBE_AUDIO_MODEL, info.quotaType);
            console.warn(`[gemini fallback] ${TRANSCRIBE_AUDIO_MODEL} failed — checking Deepgram/Groq`);
          }
        }
      }
    }

    if (!parsed && !diarize && hasDeepgramKey()) {
      console.warn('[transcription fallback] Trying Deepgram Nova-2');
      try {
        parsed = await transcribeWithDeepgram({
          cleanBase64,
          safeMime,
          totalDur,
          languageHint,
          diarize,
        });
        usedModel = 'deepgram-nova-2';
        usedFallback = hasGeminiKey();
      } catch (dgErr) {
        lastProviderError = dgErr;
        console.warn('[transcription fallback] Deepgram failed — checking Groq:', dgErr);
      }
    }

    if (!parsed && hasGroqKey()) {
      console.warn('[transcription fallback] Trying Groq Whisper + Llama');
      try {
        parsed = await transcribeWithGroq({
          cleanBase64,
          safeMime,
          totalDur,
          languageHint,
          diarize,
          knownSpeakers: Array.isArray(knownSpeakers) ? knownSpeakers : [],
        });
        usedModel = 'groq-whisper-large-v3-turbo';
        usedFallback = hasGeminiKey() || hasDeepgramKey();
      } catch (groqErr) {
        lastProviderError = groqErr;
        console.warn('[transcription fallback] Groq failed:', groqErr);
      }
    }

    if (!parsed) {
      throw lastProviderError ?? new Error('RESOURCE_EXHAUSTED: RequestsPerDay limit reached across all models');
    }

    const rawSegments = Array.isArray(parsed?.segments) ? parsed.segments : [];
    const baseCleanSegments: DiarizedSegmentOutput[] = rawSegments
      .filter((s) => typeof s?.text === 'string' && s.text.trim().length > 0)
      .map((s) => {
        const startOffsetSec = Math.max(0, Math.min(totalDur, Number(s.startOffsetSec) || 0));
        const endOffsetSec = Math.max(
          startOffsetSec + 1,
          Math.min(totalDur + 5, Number(s.endOffsetSec) || startOffsetSec + 2)
        );
        const fallbackLabel = 'Spreker 1';
        const rawLabel = (s.speakerLabel || fallbackLabel).trim();
        const numMatch = rawLabel.match(/^spreker\s*(\d+)$/i);
        const rawId = (s.speakerId || (numMatch ? `speaker-${numMatch[1]}` : 'speaker-1')).trim();
        return {
          speakerId: rawId || 'speaker-1',
          speakerLabel: rawLabel || fallbackLabel,
          voiceProfile: typeof s.voiceProfile === 'string' ? s.voiceProfile.trim() : '',
          startOffsetSec,
          endOffsetSec,
          text: s.text.trim(),
        };
      });

    const monotonicSegments = normalizeMonotonicOffsets(baseCleanSegments, totalDur);
    const cleanSegments = applySelfIntroductionNaming(
      monotonicSegments,
      Array.isArray(knownSpeakers) ? knownSpeakers : []
    );
    const speakerUpdates = normalizeSpeakerUpdates(parsed?.speakerUpdates, cleanSegments);

    res.json({
      isSpeechDetected: Boolean(parsed?.isSpeechDetected) && cleanSegments.length > 0,
      language: typeof parsed?.language === 'string' && parsed.language.trim() ? parsed.language.trim() : languageHint,
      topic: typeof parsed?.topic === 'string' ? parsed.topic.trim() : '',
      segments: cleanSegments,
      speakerUpdates,
      mode: diarize ? 'diarized' : 'verbatim',
      model: usedModel,
      usedFallback,
    });
  } catch (err) {
    console.error('[transcribe error]', err);
    const { status, message, retryAfterSec, quotaType } = extractGeminiError(err);
    res.status(status).json(
      status === 429
        ? { error: message, retryAfterSec: retryAfterSec ?? 60, quotaType: quotaType ?? 'minute' }
        : { error: message }
    );
  }
});

app.post('/api/summarize-day', async (req, res) => {
  try {
    const { dateLabel, transcriptLines } = req.body as {
      dateLabel?: string;
      transcriptLines?: Array<{ time: string; speaker: string; text: string }>;
    };

    if (!Array.isArray(transcriptLines) || transcriptLines.length === 0) {
      res.status(400).json({ error: 'Er zijn nog geen transcriptregels om samen te vatten.' });
      return;
    }

    if (!hasGeminiKey() && !hasGroqKey()) {
      res.status(500).json({ error: 'Geen GEMINI_API_KEY of GROQ_API_KEY geconfigureerd op de server.' });
      return;
    }

    const formatted = transcriptLines
      .slice(0, 600)
      .map((line) => `[${line.time}] ${line.speaker}: ${line.text}`)
      .join('\n');

    let summaryPayload: {
      title: string;
      summary: string;
      keyPoints: string[];
      actionItems: string[];
      topics: string[];
    } | null = null;
    let lastSummaryErr: unknown = null;

    if (hasGeminiKey()) {
      try {
        const { interaction } = await createInteractionWithFallback({
          system_instruction:
            'Je maakt heldere, beknopte Nederlandse dagoverzichten van opgenomen gesprekken. Gebruik uitsluitend feiten uit het transcript.',
          input: `Maak een dagoverzicht voor ${dateLabel || 'vandaag'} op basis van dit transcript:\n\n${formatted}`,
          generation_config: {
            thinking_level: 'low',
          },
          store: false,
          response_format: {
            type: 'text',
            mime_type: 'application/json',
            schema: {
              type: 'object',
              properties: {
                title: { type: 'string' },
                summary: { type: 'string' },
                keyPoints: { type: 'array', items: { type: 'string' } },
                actionItems: { type: 'array', items: { type: 'string' } },
                topics: { type: 'array', items: { type: 'string' } },
              },
              required: ['title', 'summary', 'keyPoints', 'actionItems', 'topics'],
            },
          },
        });

        const parsed = JSON.parse(interaction.output_text?.trim() || '{}');
        summaryPayload = {
          title: parsed.title || `Dagoverzicht ${dateLabel || ''}`.trim(),
          summary: parsed.summary || '',
          keyPoints: Array.isArray(parsed.keyPoints) ? parsed.keyPoints : [],
          actionItems: Array.isArray(parsed.actionItems) ? parsed.actionItems : [],
          topics: Array.isArray(parsed.topics) ? parsed.topics : [],
        };
      } catch (err) {
        lastSummaryErr = err;
        if (!isRetryableModelError(err) || !hasGroqKey()) {
          throw err;
        }
        console.warn('[summarize-day fallback] Gemini exhausted — trying Groq Llama');
      }
    }

    if (!summaryPayload && hasGroqKey()) {
      summaryPayload = await summarizeDayWithGroq({
        dateLabel: dateLabel || 'vandaag',
        formattedTranscript: formatted,
      });
    }

    if (!summaryPayload) {
      throw lastSummaryErr ?? new Error('RESOURCE_EXHAUSTED: Kon geen dagoverzicht genereren');
    }

    res.json(summaryPayload);
  } catch (err) {
    console.error('[summarize-day error]', err);
    const { status, message } = extractGeminiError(err);
    res.status(status).json({ error: message });
  }
});

interface AuditSegmentInput {
  id: string;
  time?: string;
  hourKey?: string;
  clipId?: string;
  speakerId: string;
  speakerName: string;
  text: string;
}

interface AuditSpeakerInput {
  id: string;
  name: string;
  voiceProfile?: string;
  infoCard?: {
    partnerName?: string;
    children?: string[];
    address?: string;
    hobbies?: string[];
    notes?: string;
  };
}

interface SpeakerAuditSuggestionOutput {
  segmentId: string;
  currentSpeakerId: string;
  currentSpeakerName: string;
  suggestedSpeakerId: string;
  suggestedSpeakerLabel: string;
  confidence: 'hoog' | 'gemiddeld';
  reason: string;
}

app.post('/api/audit-speakers', async (req, res) => {
  try {
    const { segments = [], knownSpeakers = [] } = req.body as {
      segments?: AuditSegmentInput[];
      knownSpeakers?: AuditSpeakerInput[];
    };

    const validSegments = Array.isArray(segments)
      ? segments
          .filter((s) => s && typeof s.id === 'string' && typeof s.text === 'string' && s.text.trim().length > 0)
          .slice(0, 140)
      : [];

    if (validSegments.length === 0) {
      res.json({
        checkedCount: 0,
        summary: 'Geen tekstfragmenten om te controleren.',
        suggestions: [],
      });
      return;
    }

    if (!hasGeminiKey() && !hasGroqKey()) {
      res.status(500).json({ error: 'Geen GEMINI_API_KEY of GROQ_API_KEY geconfigureerd op de server.' });
      return;
    }

    const segById = new Map<string, AuditSegmentInput>();
    for (const s of validSegments) segById.set(s.id, s);

    const safeKnownSpeakers = Array.isArray(knownSpeakers) ? knownSpeakers.slice(0, 30) : [];
    const knownLines = safeKnownSpeakers
      .map((s) => {
        const cardParts: string[] = [];
        if (s.voiceProfile?.trim()) cardParts.push(`stem: ${s.voiceProfile.trim()}`);
        if (s.infoCard?.partnerName?.trim()) cardParts.push(`partner: ${s.infoCard.partnerName.trim()}`);
        if (Array.isArray(s.infoCard?.children) && s.infoCard.children.length > 0) {
          cardParts.push(`kinderen: ${s.infoCard.children.join(', ')}`);
        }
        if (s.infoCard?.address?.trim()) cardParts.push(`adres: ${s.infoCard.address.trim()}`);
        if (Array.isArray(s.infoCard?.hobbies) && s.infoCard.hobbies.length > 0) {
          cardParts.push(`hobby's: ${s.infoCard.hobbies.join(', ')}`);
        }
        if (s.infoCard?.notes?.trim()) cardParts.push(`notities: ${s.infoCard.notes.trim().slice(0, 120)}`);
        return `- id: "${s.id}", naam: "${s.name}"${cardParts.length > 0 ? ` (${cardParts.join('; ')})` : ''}`;
      })
      .join('\n');

    const conversationLines = validSegments
      .map((s) => {
        const clipTag = s.clipId ? ` [clip:${s.clipId.slice(-8)}]` : '';
        return `ID=${s.id}${clipTag} [${s.time || '--:--'}] (${s.speakerId} / ${s.speakerName}): ${s.text.trim()}`;
      })
      .join('\n');

    const systemInstruction = [
      'Je bent een nauwkeurige Nederlandse spreker-auditor voor een gesprekstijdlijn.',
      'Controleer bestaande transcriptregels en spoor ALLEEN duidelijke fouten in sprekertoewijzing op:',
      '1) Vraag-en-antwoord of reacties ("ja", "nee", "klopt", "goed idee") die ten onrechte op dezelfde spreker staan als de vraagsteller vlak ervoor — wijs het antwoord toe aan een andere gesprekspartner (bestaande gesprekspartner in hetzelfde gesprek of nieuw "speaker-2" / "Spreker 2").',
      '2) Zelfvoorstellingen ("ik ben Brecht", "met Stijn", "dit is Sofie") die nog onder een generieke naam ("Spreker 1") of verkeerde naam staan — pas die spreker aan naar de echte voornaam (hergebruik het bestaande speakerId als die naam al in de bekende sprekers staat).',
      '3) Direct aanspreken bij naam: als regel A zegt "Hé Marc, hoe gaat het?" en regel B antwoordt "Goed hoor!", dan is regel A NIET Marc maar regel B wél Marc.',
      '4) Info-fiche aanwijzingen: als iemand over zijn eigen partner, kinderen, adres of hobby spreekt die exact overeenkomt met een bekende spreker uit de lijst, corrigeer dan naar die spreker.',
      'Wees conservatief: stel GEEN wijziging voor als het niet duidelijk fout is of als het om een normale doorlopende monoloog van dezelfde persoon gaat.',
      'Geef voor elke voorgestelde correctie een korte, heldere Nederlandse reden (max 12 woorden).',
      'Antwoord uitsluitend in geldige JSON volgens het schema.',
    ].join(' ');

    const userPrompt = [
      knownLines ? `Bekende sprekers:\n${knownLines}` : 'Nog geen benoemde sprekers bekend.',
      'Tijdlijnregels (chronologisch):',
      conversationLines,
      'Geef een korte Nederlandse samenvatting in "summary" en alle duidelijke correcties in "suggestions". Laat "suggestions" leeg ([]) als alles logisch lijkt.',
    ].join('\n\n');

    let rawResult: {
      summary?: string;
      suggestions?: Array<{
        segmentId?: string;
        suggestedSpeakerId?: string;
        suggestedSpeakerLabel?: string;
        confidence?: string;
        reason?: string;
      }>;
    } | null = null;
    let lastAuditErr: unknown = null;

    if (hasGeminiKey()) {
      try {
        const { interaction } = await createInteractionWithFallback({
          system_instruction: systemInstruction,
          input: userPrompt,
          generation_config: {
            thinking_level: 'medium',
          },
          store: false,
          response_format: {
            type: 'text',
            mime_type: 'application/json',
            schema: {
              type: 'object',
              properties: {
                summary: { type: 'string' },
                suggestions: {
                  type: 'array',
                  items: {
                    type: 'object',
                    properties: {
                      segmentId: { type: 'string' },
                      suggestedSpeakerId: { type: 'string' },
                      suggestedSpeakerLabel: { type: 'string' },
                      confidence: { type: 'string', enum: ['hoog', 'gemiddeld'] },
                      reason: { type: 'string' },
                    },
                    required: ['segmentId', 'suggestedSpeakerId', 'suggestedSpeakerLabel', 'confidence', 'reason'],
                  },
                },
              },
              required: ['summary', 'suggestions'],
            },
          },
        });
        rawResult = JSON.parse(interaction.output_text?.trim() || '{}');
      } catch (err) {
        lastAuditErr = err;
        if (!isRetryableModelError(err) || !hasGroqKey()) {
          throw err;
        }
        console.warn('[audit-speakers fallback] Gemini exhausted — trying Groq Llama');
      }
    }

    if (!rawResult && hasGroqKey()) {
      const apiKey = (process.env.GROQ_API_KEY || '').trim();
      recordProviderUsage('groq');
      const chatRes = await fetch('https://api.groq.com/openai/v1/chat/completions', {
        method: 'POST',
        headers: {
          Authorization: `Bearer ${apiKey}`,
          'Content-Type': 'application/json',
        },
        body: JSON.stringify({
          model: 'llama-3.3-70b-versatile',
          temperature: 0.1,
          response_format: { type: 'json_object' },
          messages: [
            {
              role: 'system',
              content:
                `${systemInstruction} Antwoord met exact: {"summary": string, "suggestions": [{"segmentId": string, "suggestedSpeakerId": string, "suggestedSpeakerLabel": string, "confidence": "hoog"|"gemiddeld", "reason": string}]}.`,
            },
            { role: 'user', content: userPrompt },
          ],
        }),
        signal: AbortSignal.timeout(45_000),
      });
      captureGroqRateHeaders(chatRes.headers);
      if (!chatRes.ok) {
        const errText = await chatRes.text().catch(() => '');
        throw new Error(`Groq audit ${chatRes.status}: ${errText.slice(0, 200)}`);
      }
      const chatData = (await chatRes.json()) as {
        choices?: Array<{ message?: { content?: string } }>;
      };
      rawResult = JSON.parse(chatData.choices?.[0]?.message?.content?.trim() || '{}');
    }

    if (!rawResult) {
      throw lastAuditErr ?? new Error('Kon sprekers niet controleren.');
    }

    const knownByName = new Map<string, AuditSpeakerInput>();
    const knownById = new Map<string, AuditSpeakerInput>();
    for (const sp of safeKnownSpeakers) {
      knownById.set(sp.id.trim().toLowerCase(), sp);
      if (sp.name?.trim()) knownByName.set(sp.name.trim().toLowerCase(), sp);
    }

    const seenSegIds = new Set<string>();
    const cleanedSuggestions: SpeakerAuditSuggestionOutput[] = [];
    for (const item of Array.isArray(rawResult.suggestions) ? rawResult.suggestions : []) {
      const segId = (item?.segmentId || '').trim();
      if (!segId || seenSegIds.has(segId)) continue;
      const orig = segById.get(segId);
      if (!orig) continue;

      let sugLabel = (item.suggestedSpeakerLabel || '').trim();
      let sugId = (item.suggestedSpeakerId || '').trim();
      if (!sugLabel && !sugId) continue;

      // Resolve against known speakers by name or id so we never create duplicate speaker entries
      const matchedKnown =
        (sugLabel ? knownByName.get(sugLabel.toLowerCase()) : undefined) ||
        (sugId ? knownById.get(sugId.toLowerCase()) : undefined);
      if (matchedKnown) {
        sugId = matchedKnown.id;
        sugLabel = matchedKnown.name;
      } else {
        if (!sugLabel) sugLabel = sugId;
        if (!sugId) {
          const numMatch = sugLabel.match(/^spreker\s*(\d+)$/i);
          sugId = numMatch
            ? `speaker-${numMatch[1]}`
            : sugLabel.toLowerCase().replace(/[^a-z0-9]+/g, '-').replace(/^-+|-+$/g, '') || 'speaker-2';
        }
      }

      // Skip no-op suggestions
      const sameId = sugId.toLowerCase() === orig.speakerId.trim().toLowerCase();
      const sameName = sugLabel.toLowerCase() === orig.speakerName.trim().toLowerCase();
      if (sameId && sameName) continue;

      seenSegIds.add(segId);
      cleanedSuggestions.push({
        segmentId: segId,
        currentSpeakerId: orig.speakerId,
        currentSpeakerName: orig.speakerName,
        suggestedSpeakerId: sugId,
        suggestedSpeakerLabel: sugLabel,
        confidence: item.confidence === 'hoog' ? 'hoog' : 'gemiddeld',
        reason: (item.reason || 'Spreker lijkt gewisseld in dit gesprek').trim().slice(0, 140),
      });
    }

    const summary =
      typeof rawResult.summary === 'string' && rawResult.summary.trim()
        ? rawResult.summary.trim()
        : cleanedSuggestions.length === 0
          ? 'Geen duidelijke sprekerfouten gevonden in deze fragmenten.'
          : `${cleanedSuggestions.length} mogelijke spreker-aanpassing${cleanedSuggestions.length === 1 ? '' : 'en'} gevonden.`;

    res.json({
      checkedCount: validSegments.length,
      summary,
      suggestions: cleanedSuggestions,
    });
  } catch (err) {
    console.error('[audit-speakers error]', err);
    const { status, message } = extractGeminiError(err);
    res.status(status).json({ error: message });
  }
});

async function startServer() {
  const isProd = process.env.NODE_ENV === 'production';

  if (!isProd) {
    const { createServer: createViteServer } = await import('vite');
    const vite = await createViteServer({
      plugins: [
        {
          name: 'disable-hmr-ws-client',
          transform(code: string, id: string) {
            if (id.replace(/\\/g, '/').endsWith('vite/dist/client/client.mjs')) {
              return {
                code: code.replace(
                  'transport.connect(createHMRHandler(handleMessage));',
                  '/* HMR WebSocket disabled in middleware mode */'
                ),
                map: null,
              };
            }
            return null;
          },
        },
      ],
      server: {
        middlewareMode: true,
        ws: false,
        hmr: false,
        watch: process.env.DISABLE_HMR === 'true' ? null : {},
      },
      appType: 'spa',
    });
    app.use(vite.middlewares);
  } else {
    const distPath = path.resolve(process.cwd(), 'dist');
    app.use(express.static(distPath));
    app.get('*', (_req, res) => {
      const indexFile = path.join(distPath, 'index.html');
      if (fs.existsSync(indexFile)) {
        res.sendFile(indexFile);
      } else {
        res.status(404).send('Build output not found.');
      }
    });
  }

  app.listen(PORT, '0.0.0.0', () => {
    console.log(`Daglog server actief op http://0.0.0.0:${PORT}`);
  });
}

startServer().catch((err) => {
  console.error('Kon server niet starten:', err);
  process.exit(1);
});

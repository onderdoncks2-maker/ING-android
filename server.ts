import express from 'express';
import dotenv from 'dotenv';
import path from 'path';
import fs from 'fs';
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

interface DiarizationResult {
  isSpeechDetected: boolean;
  language: string;
  topic: string;
  segments: DiarizedSegmentOutput[];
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
      message: 'API-sleutel ontbreekt of is ongeldig. Controleer de GEMINI_API_KEY in Settings > Secrets.',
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
      return {
        status: 429,
        quotaType: 'daily',
        retryAfterSec: 300,
        message:
          'Daglimiet (429) van alle gratis Gemini-modellen bereikt. Wacht tot morgen of stel een betaalde GEMINI_API_KEY in via Settings > Secrets.',
      };
    }
    return {
      status: 429,
      quotaType: 'minute',
      retryAfterSec,
      message: `Limiet (429) bereikt — wacht ${retryAfterSec}s en probeer opnieuw.`,
    };
  }
  if (!process.env.GEMINI_API_KEY) {
    return {
      status: 500,
      message: 'Geen GEMINI_API_KEY geconfigureerd op de server. Stel deze in via Settings > Secrets.',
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
      const interaction = (await ai.interactions.create({
        ...params,
        model,
        stream: false,
      } as never)) as { output_text?: string };
      return { interaction, usedModel: model, usedFallback: i > 0 };
    } catch (err) {
      lastErr = err;
      const info = extractGeminiError(err);
      if (!isRetryableModelError(err)) throw err;
      markModelCooldown(model, info.quotaType);
      console.warn(
        `[gemini fallback] ${model} failed (${info.status}${info.quotaType ? `/${info.quotaType}` : ''}) — trying next free model`
      );
    }
  }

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

app.get('/api/health', (_req, res) => {
  res.json({ ok: true });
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
const LIVE_IDENTIFY_COOLDOWN_MS = 60_000;

app.post('/api/identify-speaker', async (req, res) => {
  try {
    const nowMs = Date.now();
    if (nowMs - lastLiveIdentifyAtMs < LIVE_IDENTIFY_COOLDOWN_MS) {
      res.json({
        isSpeechDetected: false,
        speakerId: '',
        speakerLabel: '',
        confidence: 'laag',
      });
      return;
    }

    const {
      audioBase64,
      mimeType,
      knownSpeakers = [],
    } = req.body as {
      audioBase64?: string;
      mimeType?: string;
      knownSpeakers?: KnownSpeakerInput[];
    };

    if (!Array.isArray(knownSpeakers) || knownSpeakers.length === 0) {
      res.json({
        isSpeechDetected: false,
        speakerId: '',
        speakerLabel: '',
        confidence: 'laag',
      });
      return;
    }
    lastLiveIdentifyAtMs = nowMs;

    if (!audioBase64 || typeof audioBase64 !== 'string') {
      res.status(400).json({ error: 'Geen audiodata ontvangen.' });
      return;
    }

    if (!process.env.GEMINI_API_KEY) {
      res.status(500).json({ error: 'Geen GEMINI_API_KEY geconfigureerd op de server.' });
      return;
    }

    const safeMime = normalizeMimeType(mimeType);
    const cleanBase64 = audioBase64.includes(',') ? audioBase64.split(',')[1] : audioBase64;
    if (cleanBase64.length < 120) {
      res.json({ isSpeechDetected: false, speakerId: '', speakerLabel: '', confidence: 'laag' });
      return;
    }

    const speakerContext = knownSpeakers
      .slice(0, 12)
      .map((s) => `- id: "${s.id}", naam: "${s.name}"${s.voiceProfile ? `, stemprofiel: "${s.voiceProfile}"` : ''}`)
      .join('\n');

    const { interaction } = await createInteractionWithFallback({
      system_instruction:
        'Je identificeert razendsnel welke bekende spreker je hoort in een kort audiofragment. Antwoord uitsluitend in geldige JSON volgens het schema.',
      input: [
        {
          type: 'audio',
          data: cleanBase64,
          mime_type: safeMime,
        },
        {
          type: 'text',
          text: [
            'Luister naar dit korte live fragment en bepaal wie het meest aan het woord is.',
            'Bekende sprekers:',
            speakerContext,
            '',
            'Als er geen duidelijke spraak is, zet isSpeechDetected op false.',
            'Als er wel spraak is maar de stem komt met geen enkele bekende spreker overeen, zet speakerId op "unknown" en speakerLabel op "Onbekende spreker".',
            'Anders: hergebruik exact het speakerId en de naam uit de lijst.',
          ].join('\n'),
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
            confidence: { type: 'string', enum: ['hoog', 'gemiddeld', 'laag'] },
          },
          required: ['isSpeechDetected', 'speakerId', 'speakerLabel', 'confidence'],
        },
      },
    });

    const parsed = JSON.parse(interaction.output_text?.trim() || '{}') as {
      isSpeechDetected?: boolean;
      speakerId?: string;
      speakerLabel?: string;
      confidence?: string;
    };

    res.json({
      isSpeechDetected: Boolean(parsed.isSpeechDetected),
      speakerId: (parsed.speakerId || '').trim(),
      speakerLabel: (parsed.speakerLabel || '').trim(),
      confidence: parsed.confidence || 'gemiddeld',
    });
  } catch (err) {
    console.error('[identify-speaker error]', err);
    const { status, message } = extractGeminiError(err);
    res.status(status).json({ error: message });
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

    if (!process.env.GEMINI_API_KEY) {
      res.status(500).json({ error: 'Geen GEMINI_API_KEY geconfigureerd op de server.' });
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
          'Geef voor elke nieuwe stem een duidelijk en consistent label: "Spreker 1" (id: "speaker-1"), "Spreker 2" (id: "speaker-2"), "Spreker 3" (id: "speaker-3"), enz.',
          'Vul voor elke spreker het veld voiceProfile met een korte Nederlandse omschrijving (bijv. "mannelijke stem, laag en rustig" of "vrouwelijke stem, helder en vlot") zodat diezelfde persoon in latere fragmenten herkend blijft.',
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
            ? `Bekende sprekers (hergebruik EXACT hun id en label wanneer toonhoogte, timbre en stemprofiel overeenkomen):\n${knownSpeakerLines}\nGeef nieuwe, niet-herkende stemmen het eerstvolgende nummer ("Spreker ...", bijv. "Spreker 2", "Spreker 3").`
            : 'Label de stemmen consequent als "Spreker 1" (speaker-1), "Spreker 2" (speaker-2), "Spreker 3" (speaker-3), enz.',
          'Let extra scherp op stemwisselingen bij vragen en antwoorden, overgangen en korte tussenwerpsels. Maak voor elke beurt een apart segment met realistische startOffsetSec en endOffsetSec (in seconden vanaf 0 tot de totale duur).',
          'Vul bij elk nieuw gevonden sprekerprofiel het veld voiceProfile in (geschatte stemhoogte, klank en tempo in 3-6 woorden).',
          'Voeg indien zinvol een kort onderwerp (2-5 woorden) toe in het veld topic.',
        ].join('\n\n')
      : `Transcribeer deze opname (${totalDur} seconden) woordelijk in ${langLabel} in één segment met speakerId "speaker-1" en speakerLabel "Spreker 1".`;

    let parsed: Partial<DiarizationResult> | null = null;
    let usedModel = '';
    let usedFallback = false;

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
            },
            required: ['isSpeechDetected', 'language', 'topic', 'segments'],
          },
        },
      });
      usedModel = result.usedModel;
      usedFallback = result.usedFallback;
      parsed = JSON.parse(result.interaction.output_text?.trim() || '{}') as Partial<DiarizationResult>;
    } catch (primaryCascadeErr) {
      if (!isRetryableModelError(primaryCascadeErr) || isModelInCooldown(TRANSCRIBE_AUDIO_MODEL)) {
        throw primaryCascadeErr;
      }
      console.warn(
        `[gemini fallback] General models exhausted — trying ${TRANSCRIBE_AUDIO_MODEL} (v1beta)`
      );
      try {
        const audioPrompt = diarize
          ? `Transcribeer deze audio woordelijk in ${langLabel}. Zet bij elke stemwisseling de spreker ervoor als "[Spreker 1]: tekst" en "[Spreker 2]: tekst". Als er geen spraak is, antwoord uitsluitend [GEEN_SPRAAK].`
          : `Transcribeer deze audio woordelijk in ${langLabel}. Als er geen spraak is, antwoord uitsluitend [GEEN_SPRAAK].`;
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
        const info = extractGeminiError(audioErr);
        markModelCooldown(TRANSCRIBE_AUDIO_MODEL, info.quotaType);
        throw audioErr;
      }
    }

    const rawSegments = Array.isArray(parsed?.segments) ? parsed.segments : [];
    const cleanSegments: DiarizedSegmentOutput[] = rawSegments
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

    res.json({
      isSpeechDetected: Boolean(parsed?.isSpeechDetected) && cleanSegments.length > 0,
      language: typeof parsed?.language === 'string' && parsed.language.trim() ? parsed.language.trim() : languageHint,
      topic: typeof parsed?.topic === 'string' ? parsed.topic.trim() : '',
      segments: cleanSegments,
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

    if (!process.env.GEMINI_API_KEY) {
      res.status(500).json({ error: 'Geen GEMINI_API_KEY geconfigureerd op de server.' });
      return;
    }

    const formatted = transcriptLines
      .slice(0, 600)
      .map((line) => `[${line.time}] ${line.speaker}: ${line.text}`)
      .join('\n');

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
    res.json({
      title: parsed.title || `Dagoverzicht ${dateLabel || ''}`.trim(),
      summary: parsed.summary || '',
      keyPoints: Array.isArray(parsed.keyPoints) ? parsed.keyPoints : [],
      actionItems: Array.isArray(parsed.actionItems) ? parsed.actionItems : [],
      topics: Array.isArray(parsed.topics) ? parsed.topics : [],
    });
  } catch (err) {
    console.error('[summarize-day error]', err);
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

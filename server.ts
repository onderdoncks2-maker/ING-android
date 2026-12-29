import express from 'express';
import dotenv from 'dotenv';
import path from 'path';
import fs from 'fs';
import { GoogleGenAI } from '@google/genai';

dotenv.config();

const PORT = Number(process.env.PORT) || 3000;
const app = express();

app.use(express.json({ limit: '45mb' }));

// Shared Gemini client for multimodal diarization and daily summaries
const ai = new GoogleGenAI({
  apiKey: process.env.GEMINI_API_KEY,
  httpOptions: { headers: { 'User-Agent': 'aistudio-build' } },
});

// Dedicated v1beta client for gemini-3.5-transcribe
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

function extractGeminiError(err: unknown): { status: number; message: string } {
  const raw = err instanceof Error ? err.message : String(err);
  if (raw.includes('PERMISSION_DENIED') || raw.includes('API_KEY_INVALID') || raw.includes('401') || raw.includes('403')) {
    return {
      status: 403,
      message: 'API-sleutel ontbreekt of is ongeldig. Controleer de GEMINI_API_KEY in Settings > Secrets.',
    };
  }
  if (raw.includes('RESOURCE_EXHAUSTED') || raw.includes('429')) {
    return {
      status: 429,
      message: 'Limiet bereikt voor de transcriptie-API. Wacht even en probeer het opnieuw.',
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

app.get('/api/health', (_req, res) => {
  res.json({ ok: true });
});

app.post('/api/identify-speaker', async (req, res) => {
  try {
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

    const interaction = await ai.interactions.create({
      model: 'gemini-helium',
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

    // Fast verbatim transcription via gemini-3.5-transcribe (v1beta)
    if (!diarize) {
      const interaction = await audioAi.interactions.create({
        model: 'gemini-3.5-transcribe',
        input: [
          {
            type: 'audio',
            data: cleanBase64,
            mime_type: safeMime,
          },
          {
            type: 'text',
            text:
              languageHint === 'auto'
                ? 'Transcribeer deze audio zo nauwkeurig mogelijk in de gesproken taal. Geef alleen de gesproken tekst terug; als er geen spraak is, geef een lege string terug.'
                : `Transcribeer deze audio nauwkeurig (${languageHint === 'nl' ? 'Nederlands' : languageHint}). Geef alleen de gesproken tekst terug; als er geen spraak is, geef een lege string terug.`,
          },
        ],
        store: false,
      });

      const text = (interaction.output_text ?? '').trim();
      const hasSpeech = text.length > 0 && !/^(geen spraak|stilte|\[stilte\]|\[geen spraak\])$/i.test(text);

      res.json({
        isSpeechDetected: hasSpeech,
        language: languageHint,
        topic: '',
        segments: hasSpeech
          ? [
              {
                speakerId: 'speaker-1',
                speakerLabel: knownSpeakers[0]?.name || 'Spreker 1',
                voiceProfile: knownSpeakers[0]?.voiceProfile || '',
                startOffsetSec: 0,
                endOffsetSec: Math.max(1, Math.round(durationSec)),
                text,
              },
            ]
          : [],
        mode: 'verbatim',
      });
      return;
    }

    // Multimodal speaker diarization via gemini-helium
    const speakerContext =
      Array.isArray(knownSpeakers) && knownSpeakers.length > 0
        ? knownSpeakers
            .slice(0, 12)
            .map((s) => `- id: "${s.id}", naam: "${s.name}"${s.voiceProfile ? `, stemprofiel: "${s.voiceProfile}"` : ''}`)
            .join('\n')
        : 'Nog geen bekende sprekers.';

    const langDirective =
      languageHint === 'auto'
        ? 'Detecteer automatisch de gesproken taal (meestal Nederlands of Engels) en schrijf in die taal uit.'
        : `De primaire taal is ${languageHint === 'nl' ? 'Nederlands' : languageHint === 'en' ? 'Engels' : languageHint}. Als iemand even een andere taal spreekt, schrijf die exact uit.`;

    const prompt = [
      'Luister zeer aandachtig naar deze audio-opname van een of meer gesprekken.',
      langDirective,
      `Totale duur van deze audio: ongeveer ${Math.max(1, Math.round(durationSec))} seconden.`,
      '',
      'Eerder herkende sprekers van vandaag (hergebruik exact hetzelfde speakerId en speakerLabel als een stem duidelijk overeenkomt):',
      speakerContext,
      '',
      'Regels:',
      '1. Maak onderscheid tussen verschillende stemmen (toonhoogte, timbre, tempo, accent, positie). Gebruik voor een nieuwe stem een nieuw oplopend speakerId zoals "speaker-2", "speaker-3", enz., en speakerLabel "Spreker 2", "Spreker 3", enz.',
      '2. Geef per spreker een korte stemomschrijving in voiceProfile (bijv. "Diepe mannenstem, rustig tempo") zodat we deze persoon in latere fragmenten beter kunnen herkennen.',
      '3. Transcribeer letterlijk maar leesbaar (met hoofdletters en leestekens). Verzin GEEN tekst.',
      '4. Als er alleen stilte, ruis, verkeer of muziek zonder duidelijke spraak is, zet isSpeechDetected op false en segments op [].',
      '5. Geef startOffsetSec en endOffsetSec als realistische seconden binnen het fragment.',
      '6. Geef in topic een korte titel van 2 tot 5 woorden over het onderwerp (of lege string als er geen spraak is).',
    ].join('\n');

    const interaction = await ai.interactions.create({
      model: 'gemini-helium',
      system_instruction:
        'Je bent een uiterst nauwkeurige Nederlandse transcriptie- en sprekerherkenningsexpert. Je retourneert altijd geldige JSON volgens het gevraagde schema. Hallucineer nooit tekst bij stilte of achtergrondgeluid.',
      input: [
        {
          type: 'audio',
          data: cleanBase64,
          mime_type: safeMime,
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
                required: ['speakerId', 'speakerLabel', 'voiceProfile', 'startOffsetSec', 'endOffsetSec', 'text'],
              },
            },
          },
          required: ['isSpeechDetected', 'language', 'topic', 'segments'],
        },
      },
    });

    const rawJson = interaction.output_text?.trim() || '{}';
    let parsed: DiarizationResult;
    try {
      parsed = JSON.parse(rawJson) as DiarizationResult;
    } catch {
      res.status(502).json({ error: 'Kon het transcriptie-antwoord niet uitlezen.' });
      return;
    }

    const cleanSegments = Array.isArray(parsed.segments)
      ? parsed.segments
          .filter((s) => s && typeof s.text === 'string' && s.text.trim().length > 0)
          .map((s, idx) => ({
            speakerId: (s.speakerId || `speaker-${idx + 1}`).trim(),
            speakerLabel: (s.speakerLabel || `Spreker ${idx + 1}`).trim(),
            voiceProfile: (s.voiceProfile || '').trim(),
            startOffsetSec: Math.max(0, Number(s.startOffsetSec) || 0),
            endOffsetSec: Math.max(Number(s.startOffsetSec) || 0, Number(s.endOffsetSec) || 0),
            text: s.text.trim(),
          }))
      : [];

    res.json({
      isSpeechDetected: Boolean(parsed.isSpeechDetected) && cleanSegments.length > 0,
      language: parsed.language || languageHint,
      topic: (parsed.topic || '').trim(),
      segments: cleanSegments,
      mode: 'diarized',
    });
  } catch (err) {
    console.error('[transcribe error]', err);
    const { status, message } = extractGeminiError(err);
    res.status(status).json({ error: message });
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

    const interaction = await ai.interactions.create({
      model: 'gemini-helium',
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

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
          'Je bent een uiterst nauwkeurige Nederlandse audio-transcribent en sprekerdiarisator.',
          'Luister zorgvuldig naar stemklank, toonhoogte, tempo en spreekstijl om verschillende personen betrouwbaar van elkaar te scheiden.',
          'Start bij ELKE stemwisseling een nieuw object in segments.',
          'Gebruik voor nieuwe of onbekende stemmen consequent "Spreker 1" (id: "speaker-1"), "Spreker 2" (id: "speaker-2"), "Spreker 3" (id: "speaker-3"), enz.',
          'Houd binnen hetzelfde audiofragment voor dezelfde stem altijd EXACT hetzelfde nummer en label aan.',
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
            ? `Bekende sprekers (hergebruik exact hun id en label als de stem overeenkomt):\n${knownSpeakerLines}\nGeef eventuele andere stemmen het eerstvolgende nummer ("Spreker ...", bijv. "Spreker 1", "Spreker 2", "Spreker 3").`
            : 'Label de stemmen consequent als "Spreker 1" (speaker-1), "Spreker 2" (speaker-2), "Spreker 3" (speaker-3), enz.',
          'Maak bij iedere sprekerwissel een apart segment met realistische startOffsetSec en endOffsetSec (in seconden vanaf 0 tot de totale duur).',
          'Voeg indien zinvol een kort onderwerp (2-5 woorden) toe in het veld topic.',
        ].join('\n\n')
      : `Transcribeer deze opname (${totalDur} seconden) woordelijk in ${langLabel} in één segment met speakerId "speaker-1" en speakerLabel "Spreker 1".`;

    const interaction = await ai.interactions.create({
      model: 'gemini-helium',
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

    const parsed = JSON.parse(interaction.output_text?.trim() || '{}') as Partial<DiarizationResult>;
    const rawSegments = Array.isArray(parsed.segments) ? parsed.segments : [];
    const cleanSegments: DiarizedSegmentOutput[] = rawSegments
      .filter((s) => typeof s?.text === 'string' && s.text.trim().length > 0)
      .map((s, idx) => {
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
      isSpeechDetected: Boolean(parsed.isSpeechDetected) && cleanSegments.length > 0,
      language: typeof parsed.language === 'string' && parsed.language.trim() ? parsed.language.trim() : languageHint,
      topic: typeof parsed.topic === 'string' ? parsed.topic.trim() : '',
      segments: cleanSegments,
      mode: diarize ? 'diarized' : 'verbatim',
      model: 'gemini-helium',
    });
  } catch (err) {
    console.error('[transcribe error]', err);
    const { status, message } = extractGeminiError(err);
    res.status(status).json(
      status === 429 ? { error: message, retryAfterSec: 60 } : { error: message }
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

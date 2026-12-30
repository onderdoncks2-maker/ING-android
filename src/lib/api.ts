import type { DaySummary, SpeakerProfile } from '../types';

export interface TranscribeSegmentDTO {
  speakerId: string;
  speakerLabel: string;
  voiceProfile: string;
  startOffsetSec: number;
  endOffsetSec: number;
  text: string;
}

export interface SpeakerUpdateDTO {
  speakerId: string;
  speakerLabel?: string;
  partnerName?: string;
  children?: string[];
  address?: string;
  hobbies?: string[];
  notes?: string;
}

export interface TranscribeResponseDTO {
  isSpeechDetected: boolean;
  language: string;
  topic: string;
  segments: TranscribeSegmentDTO[];
  speakerUpdates?: SpeakerUpdateDTO[];
  mode: 'diarized' | 'verbatim';
}

export function blobToBase64(blob: Blob): Promise<string> {
  return new Promise((resolve, reject) => {
    const reader = new FileReader();
    reader.onloadend = () => {
      const result = typeof reader.result === 'string' ? reader.result : '';
      resolve(result);
    };
    reader.onerror = () => reject(reader.error || new Error('Kon audiobestand niet lezen.'));
    reader.readAsDataURL(blob);
  });
}

export class TranscribeApiError extends Error {
  status: number;
  retryAfterSec?: number;
  quotaType?: 'minute' | 'daily' | 'other';

  constructor(
    message: string,
    status: number,
    retryAfterSec?: number,
    quotaType?: 'minute' | 'daily' | 'other'
  ) {
    super(message);
    this.name = 'TranscribeApiError';
    this.status = status;
    this.retryAfterSec = retryAfterSec;
    this.quotaType = quotaType;
  }
}

export async function transcribeAudioChunk(params: {
  blob: Blob;
  mimeType: string;
  durationSec: number;
  knownSpeakers: SpeakerProfile[];
  languageHint: 'nl' | 'en' | 'auto';
  diarize: boolean;
}): Promise<TranscribeResponseDTO> {
  const audioBase64 = await blobToBase64(params.blob);

  const response = await fetch('/api/transcribe', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({
      audioBase64,
      mimeType: params.mimeType,
      durationSec: params.durationSec,
      languageHint: params.languageHint,
      diarize: params.diarize,
      knownSpeakers: params.knownSpeakers.map((s) => ({
        id: s.id,
        name: s.name,
        voiceProfile: s.voiceProfile,
      })),
    }),
  });

  if (!response.ok) {
    let message = `Fout bij transcriberen (${response.status}).`;
    let retryAfterSec: number | undefined;
    let quotaType: 'minute' | 'daily' | 'other' | undefined;
    try {
      const data = (await response.json()) as {
        error?: string;
        retryAfterSec?: number;
        quotaType?: 'minute' | 'daily' | 'other';
      };
      if (data?.error) message = data.error;
      if (typeof data?.retryAfterSec === 'number') retryAfterSec = data.retryAfterSec;
      if (data?.quotaType) quotaType = data.quotaType;
    } catch {
      // ignore json parse failure
    }
    throw new TranscribeApiError(message, response.status, retryAfterSec, quotaType);
  }

  return (await response.json()) as TranscribeResponseDTO;
}

export async function requestDaySummary(params: {
  dateLabel: string;
  transcriptLines: Array<{ time: string; speaker: string; text: string }>;
}): Promise<Omit<DaySummary, 'dateKey' | 'generatedAt'>> {
  const response = await fetch('/api/summarize-day', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(params),
  });

  if (!response.ok) {
    let message = `Kon dagoverzicht niet maken (${response.status}).`;
    try {
      const data = (await response.json()) as { error?: string };
      if (data?.error) message = data.error;
    } catch {
      // ignore
    }
    throw new Error(message);
  }

  return (await response.json()) as Omit<DaySummary, 'dateKey' | 'generatedAt'>;
}

export interface LiveSpeakerResponseDTO {
  isSpeechDetected: boolean;
  speakerId: string;
  speakerLabel: string;
  voiceProfile?: string;
  confidence: 'hoog' | 'gemiddeld' | 'laag';
  skippedCooldown?: boolean;
  rateLimited?: boolean;
  retryAfterSec?: number;
}

export async function identifyLiveSpeaker(params: {
  blob: Blob;
  mimeType: string;
  knownSpeakers: SpeakerProfile[];
  previousSpeakerId?: string;
  previousSpeakerLabel?: string;
}): Promise<LiveSpeakerResponseDTO> {
  const audioBase64 = await blobToBase64(params.blob);
  const response = await fetch('/api/identify-speaker', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({
      audioBase64,
      mimeType: params.mimeType,
      previousSpeakerId: params.previousSpeakerId || '',
      previousSpeakerLabel: params.previousSpeakerLabel || '',
      knownSpeakers: params.knownSpeakers.map((s) => ({
        id: s.id,
        name: s.name,
        voiceProfile: s.voiceProfile,
      })),
    }),
  });

  if (response.status === 429) {
    let retryAfterSec = 35;
    try {
      const data = (await response.json()) as { retryAfterSec?: number };
      if (typeof data?.retryAfterSec === 'number' && data.retryAfterSec > 0) {
        retryAfterSec = data.retryAfterSec;
      }
    } catch {
      // ignore
    }
    return {
      isSpeechDetected: false,
      speakerId: '',
      speakerLabel: '',
      confidence: 'laag',
      rateLimited: true,
      retryAfterSec,
    };
  }

  if (!response.ok) {
    throw new Error(`Kon live spreker niet bepalen (${response.status}).`);
  }

  return (await response.json()) as LiveSpeakerResponseDTO;
}

export interface SpeakerAuditSuggestionDTO {
  segmentId: string;
  currentSpeakerId: string;
  currentSpeakerName: string;
  suggestedSpeakerId: string;
  suggestedSpeakerName: string;
  confidence: 'hoog' | 'gemiddeld' | 'laag';
  reason: string;
}

export interface SpeakerAuditResponseDTO {
  checkedCount: number;
  summary: string;
  suggestions: SpeakerAuditSuggestionDTO[];
}

export async function auditTimelineSpeakers(params: {
  segments: Array<{
    id: string;
    time: string;
    speakerId: string;
    speakerName: string;
    text: string;
    locationLabel?: string;
    chunkId?: string;
  }>;
  knownSpeakers: SpeakerProfile[];
}): Promise<SpeakerAuditResponseDTO> {
  const response = await fetch('/api/audit-speakers', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({
      segments: params.segments,
      knownSpeakers: params.knownSpeakers.map((s) => ({
        id: s.id,
        name: s.name,
        voiceProfile: s.voiceProfile,
        infoCard: s.infoCard,
      })),
    }),
  });

  if (!response.ok) {
    let message = `Kon sprekers niet controleren (${response.status}).`;
    try {
      const data = (await response.json()) as { error?: string };
      if (data?.error) message = data.error;
    } catch {
      // ignore json parse failure
    }
    throw new Error(message);
  }

  return (await response.json()) as SpeakerAuditResponseDTO;
}

export interface ApiProviderQuotaDTO {
  configured: boolean;
  liveVerified?: boolean;
  used: number;
  remaining: number | null;
  limit: number | null;
  unit?: string;
  displayValue: string;
  statusNote: string;
  exhausted: boolean;
  period: 'dag' | 'tegoed';
}

export interface ApiHealthResponseDTO {
  ok: boolean;
  providers: {
    gemini: boolean;
    deepgram: boolean;
    groq: boolean;
  };
  quotas?: {
    gemini: ApiProviderQuotaDTO;
    deepgram: ApiProviderQuotaDTO;
    groq: ApiProviderQuotaDTO;
  };
}

export async function fetchApiHealth(forceRefresh = false): Promise<ApiHealthResponseDTO> {
  const url = forceRefresh ? '/api/health?refresh=1' : '/api/health';
  const response = await fetch(url, { cache: 'no-store' });
  if (!response.ok) {
    throw new Error(`Statusfout (${response.status})`);
  }
  return (await response.json()) as ApiHealthResponseDTO;
}

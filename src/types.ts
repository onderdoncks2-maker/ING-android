export type AppTab = 'record' | 'timeline' | 'speakers' | 'files';

export interface SpeakerInfoCard {
  partnerName?: string;
  children?: string[];
  address?: string;
  hobbies?: string[];
  notes?: string;
}

export interface SpeakerProfile {
  id: string;
  name: string;
  color: string;
  voiceProfile: string;
  avatarDataUrl?: string;
  infoCard?: SpeakerInfoCard;
  isSelf?: boolean;
  createdAt: string;
}

export interface TranscriptSegment {
  id: string;
  dateKey: string; // YYYY-MM-DD
  hourKey?: string; // YYYY-MM-DDTHH
  chunkId: string;
  speakerId: string;
  startTimeIso: string; // absolute wall-clock ISO timestamp
  endTimeIso: string;
  offsetStartSec?: number; // offset inside chunkId audio blob
  offsetEndSec?: number;
  durationSec: number;
  text: string;
  topic?: string;
  source: 'live' | 'upload';
  language?: string;
  locationLabel?: string;
  latitude?: number;
  longitude?: number;
  entryType?: 'transcript' | 'call';
  callDirection?: 'incoming' | 'outgoing' | 'missed';
  phoneNumber?: string;
}

export interface AudioClip {
  id: string; // matches chunkId
  dateKey: string;
  hourKey: string;
  startTimeIso: string;
  durationSec: number;
  mimeType: string;
  sizeBytes: number;
  blob: Blob;
  source: 'live' | 'upload';
}

export interface AudioClipMeta {
  id: string;
  dateKey: string;
  hourKey: string;
  startTimeIso: string;
  durationSec: number;
  mimeType: string;
  sizeBytes: number;
  source: 'live' | 'upload';
}

export interface DaySummary {
  dateKey: string;
  title: string;
  summary: string;
  keyPoints: string[];
  actionItems: string[];
  topics: string[];
  generatedAt: string;
}

export interface PendingChunk {
  id: string;
  dateKey: string;
  hourKey?: string;
  startTimeIso: string;
  durationSec: number;
  mimeType: string;
  blob: Blob;
  status: 'queued' | 'processing' | 'error';
  errorMessage?: string;
  attempts: number;
  source: 'live' | 'upload';
  locationLabel?: string;
  latitude?: number;
  longitude?: number;
}

export type MicSelectionMode = 'auto' | 'headset' | 'device' | 'dual';

export interface RecorderSettings {
  chunkDurationSec: 30 | 60 | 120 | 300 | 600 | 900;
  diarize: boolean;
  skipSilence: boolean;
  silenceThreshold: number; // 0.005 - 0.08 RMS
  languageHint: 'nl' | 'en' | 'auto';
  keepScreenAwake: boolean;
  autoSplitOnHour: boolean;
  autoExportPerHour: boolean;
  keepAudioClips: boolean;
  darkMode: boolean;
  micMode: MicSelectionMode;
  preferredMicId: string;
}

export const DEFAULT_SETTINGS: RecorderSettings = {
  chunkDurationSec: 900,
  diarize: true,
  skipSilence: true,
  silenceThreshold: 0.015,
  languageHint: 'nl',
  keepScreenAwake: true,
  autoSplitOnHour: true,
  autoExportPerHour: false,
  keepAudioClips: true,
  darkMode: true,
  micMode: 'auto',
  preferredMicId: '',
};

export const SPEAKER_PALETTE = [
  '#C2410C', // Vermilion
  '#0F766E', // Deep Teal
  '#1D4ED8', // Cobalt
  '#7E22CE', // Plum
  '#B45309', // Amber
  '#BE123C', // Crimson
  '#047857', // Emerald
  '#4338CA', // Indigo
];

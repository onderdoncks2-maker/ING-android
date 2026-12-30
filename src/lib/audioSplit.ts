export interface PreparedAudioPart {
  blob: Blob;
  mimeType: string;
  durationSec: number;
  offsetFromStartSec: number;
  label: string;
}

const MAX_DIRECT_BYTES = 8 * 1024 * 1024; // 8 MB direct upload without re-encoding
const TARGET_SAMPLE_RATE = 16000;
const CHUNK_SECONDS = 240; // 4 minutes @ 16kHz mono PCM16 ~= 7.68 MB (safe under inline API limits)

function writeString(view: DataView, offset: number, text: string) {
  for (let i = 0; i < text.length; i++) {
    view.setUint8(offset + i, text.charCodeAt(i));
  }
}

function encodeMonoWav(samples: Float32Array, sampleRate: number): Blob {
  const byteLength = samples.length * 2;
  const buffer = new ArrayBuffer(44 + byteLength);
  const view = new DataView(buffer);

  writeString(view, 0, 'RIFF');
  view.setUint32(4, 36 + byteLength, true);
  writeString(view, 8, 'WAVE');
  writeString(view, 12, 'fmt ');
  view.setUint32(16, 16, true); // PCM chunk size
  view.setUint16(20, 1, true); // PCM format
  view.setUint16(22, 1, true); // mono
  view.setUint32(24, sampleRate, true);
  view.setUint32(28, sampleRate * 2, true); // byte rate
  view.setUint16(32, 2, true); // block align
  view.setUint16(34, 16, true); // bits per sample
  writeString(view, 36, 'data');
  view.setUint32(40, byteLength, true);

  let offset = 44;
  for (let i = 0; i < samples.length; i++, offset += 2) {
    const s = Math.max(-1, Math.min(1, samples[i]));
    view.setInt16(offset, s < 0 ? s * 0x8000 : s * 0x7fff, true);
  }
  return new Blob([buffer], { type: 'audio/wav' });
}

function inferMimeType(file: File): string {
  if (file.type && file.type.startsWith('audio/')) return file.type;
  const ext = file.name.split('.').pop()?.toLowerCase() || '';
  const map: Record<string, string> = {
    m4a: 'audio/mp4',
    mp4: 'audio/mp4',
    mp3: 'audio/mpeg',
    wav: 'audio/wav',
    ogg: 'audio/ogg',
    aac: 'audio/aac',
    flac: 'audio/flac',
    webm: 'audio/webm',
  };
  return map[ext] || 'audio/mp4';
}

function readDurationFallback(file: File): Promise<number> {
  return new Promise((resolve) => {
    const audio = document.createElement('audio');
    const url = URL.createObjectURL(file);
    audio.preload = 'metadata';
    audio.onloadedmetadata = () => {
      const dur = Number.isFinite(audio.duration) ? audio.duration : 0;
      URL.revokeObjectURL(url);
      resolve(Math.max(1, dur));
    };
    audio.onerror = () => {
      URL.revokeObjectURL(url);
      resolve(Math.max(5, Math.round(file.size / 16000)));
    };
    audio.src = url;
  });
}

async function decodeAndSplitToWavChunks(file: File): Promise<PreparedAudioPart[]> {
  const arrayBuffer = await file.arrayBuffer();
  const AudioCtx =
    window.AudioContext ||
    (window as unknown as { webkitAudioContext: typeof AudioContext }).webkitAudioContext;
  const decodeCtx = new AudioCtx();
  let decoded: AudioBuffer;
  try {
    decoded = await decodeCtx.decodeAudioData(arrayBuffer.slice(0));
  } finally {
    await decodeCtx.close().catch(() => {});
  }

  // Mix down to mono and resample cleanly to 16 kHz via OfflineAudioContext
  const targetLength = Math.max(1, Math.ceil(decoded.duration * TARGET_SAMPLE_RATE));
  const offline = new OfflineAudioContext(1, targetLength, TARGET_SAMPLE_RATE);
  const source = offline.createBufferSource();
  source.buffer = decoded;
  source.connect(offline.destination);
  source.start(0);
  const rendered = await offline.startRendering();
  const channel = rendered.getChannelData(0);

  const samplesPerChunk = CHUNK_SECONDS * TARGET_SAMPLE_RATE;
  const totalParts = Math.max(1, Math.ceil(channel.length / samplesPerChunk));
  const parts: PreparedAudioPart[] = [];

  for (let i = 0; i < totalParts; i++) {
    const startSample = i * samplesPerChunk;
    const endSample = Math.min(channel.length, startSample + samplesPerChunk);
    const slice = channel.subarray(startSample, endSample);
    const durSec = Math.max(1, slice.length / TARGET_SAMPLE_RATE);
    parts.push({
      blob: encodeMonoWav(slice, TARGET_SAMPLE_RATE),
      mimeType: 'audio/wav',
      durationSec: durSec,
      offsetFromStartSec: startSample / TARGET_SAMPLE_RATE,
      label: totalParts > 1 ? `${file.name} (deel ${i + 1}/${totalParts})` : file.name,
    });
  }
  return parts;
}

export async function prepareImportedAudioFile(file: File): Promise<PreparedAudioPart[]> {
  if (file.size <= MAX_DIRECT_BYTES) {
    const durationSec = await readDurationFallback(file);
    return [
      {
        blob: file,
        mimeType: inferMimeType(file),
        durationSec,
        offsetFromStartSec: 0,
        label: file.name,
      },
    ];
  }

  if (file.size > 150 * 1024 * 1024) {
    throw new Error('Bestand is groter dan 150 MB. Knip de opname eerst in kleinere delen.');
  }

  return await decodeAndSplitToWavChunks(file);
}

export async function mergeAudioBlobsToWav(
  blobs: Blob[]
): Promise<{ blob: Blob; mimeType: string; durationSec: number } | null> {
  if (blobs.length < 2) return null;
  const AudioCtx =
    window.AudioContext ||
    (window as unknown as { webkitAudioContext: typeof AudioContext }).webkitAudioContext;
  const decodeCtx = new AudioCtx();
  const renderedChannels: Float32Array[] = [];
  let totalSamples = 0;

  try {
    for (const blob of blobs) {
      const buf = await blob.arrayBuffer();
      const decoded = await decodeCtx.decodeAudioData(buf.slice(0));
      const targetLen = Math.max(1, Math.ceil(decoded.duration * TARGET_SAMPLE_RATE));
      const offline = new OfflineAudioContext(1, targetLen, TARGET_SAMPLE_RATE);
      const src = offline.createBufferSource();
      src.buffer = decoded;
      src.connect(offline.destination);
      src.start(0);
      const rendered = await offline.startRendering();
      const data = rendered.getChannelData(0);
      renderedChannels.push(data);
      totalSamples += data.length;
    }
  } finally {
    await decodeCtx.close().catch(() => {});
  }

  if (renderedChannels.length < 2 || totalSamples <= 0) return null;
  const combined = new Float32Array(totalSamples);
  let offset = 0;
  for (const ch of renderedChannels) {
    combined.set(ch, offset);
    offset += ch.length;
  }

  return {
    blob: encodeMonoWav(combined, TARGET_SAMPLE_RATE),
    mimeType: 'audio/wav',
    durationSec: Math.max(1, totalSamples / TARGET_SAMPLE_RATE),
  };
}

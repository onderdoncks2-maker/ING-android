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

function readAscii(view: DataView, offset: number, length: number): string {
  let out = '';
  for (let i = 0; i < length; i++) {
    out += String.fromCharCode(view.getUint8(offset + i));
  }
  return out;
}

function buildWavHeaderBytes(dataByteLength: number, sampleRate: number, numChannels: number, bitsPerSample: number, audioFormat: number): Uint8Array {
  const buffer = new ArrayBuffer(44);
  const view = new DataView(buffer);
  const blockAlign = (numChannels * bitsPerSample) >> 3;
  const byteRate = sampleRate * blockAlign;
  writeString(view, 0, 'RIFF');
  view.setUint32(4, 36 + dataByteLength, true);
  writeString(view, 8, 'WAVE');
  writeString(view, 12, 'fmt ');
  view.setUint32(16, 16, true);
  view.setUint16(20, audioFormat, true);
  view.setUint16(22, numChannels, true);
  view.setUint32(24, sampleRate, true);
  view.setUint32(28, byteRate, true);
  view.setUint16(32, blockAlign, true);
  view.setUint16(34, bitsPerSample, true);
  writeString(view, 36, 'data');
  view.setUint32(40, dataByteLength, true);
  return new Uint8Array(buffer);
}

async function trySliceLargeWavFile(file: File): Promise<PreparedAudioPart[] | null> {
  const ext = file.name.split('.').pop()?.toLowerCase() || '';
  if (ext !== 'wav' && file.type !== 'audio/wav' && file.type !== 'audio/x-wav') {
    return null;
  }
  const headerSlice = await file.slice(0, Math.min(file.size, 65536)).arrayBuffer();
  if (headerSlice.byteLength < 44) return null;
  const view = new DataView(headerSlice);
  if (readAscii(view, 0, 4) !== 'RIFF' || readAscii(view, 8, 4) !== 'WAVE') return null;

  let offset = 12;
  let audioFormat = 1;
  let numChannels = 1;
  let sampleRate = 16000;
  let bitsPerSample = 16;
  let foundFmt = false;
  let dataStart = -1;
  let dataSize = 0;

  while (offset + 8 <= headerSlice.byteLength) {
    const chunkId = readAscii(view, offset, 4);
    const chunkSize = view.getUint32(offset + 4, true);
    if (chunkId === 'fmt ' && offset + 24 <= headerSlice.byteLength) {
      audioFormat = view.getUint16(offset + 8, true);
      numChannels = view.getUint16(offset + 10, true);
      sampleRate = view.getUint32(offset + 12, true);
      bitsPerSample = view.getUint16(offset + 22, true);
      foundFmt = true;
    } else if (chunkId === 'data') {
      dataStart = offset + 8;
      dataSize = Math.min(chunkSize || (file.size - dataStart), file.size - dataStart);
      break;
    }
    offset += 8 + chunkSize + (chunkSize % 2);
  }

  if (!foundFmt || dataStart < 0 || dataSize <= 0 || (audioFormat !== 1 && audioFormat !== 3)) {
    return null;
  }

  const blockAlign = Math.max(1, (numChannels * bitsPerSample) >> 3);
  const byteRate = Math.max(1, sampleRate * blockAlign);
  const maxChunkBytes = Math.max(blockAlign, Math.floor((8 * 1024 * 1024) / blockAlign) * blockAlign);
  const targetSecBytes = Math.floor((CHUNK_SECONDS * byteRate) / blockAlign) * blockAlign;
  const chunkByteSize = Math.max(blockAlign, Math.min(maxChunkBytes, targetSecBytes));
  const totalParts = Math.max(1, Math.ceil(dataSize / chunkByteSize));
  const parts: PreparedAudioPart[] = [];

  for (let i = 0; i < totalParts; i++) {
    const relStart = i * chunkByteSize;
    const relEnd = Math.min(dataSize, relStart + chunkByteSize);
    const sliceLen = relEnd - relStart;
    if (sliceLen <= 0) break;
    const header = buildWavHeaderBytes(sliceLen, sampleRate, numChannels, bitsPerSample, audioFormat);
    const pcmSlice = file.slice(dataStart + relStart, dataStart + relEnd);
    const chunkBlob = new Blob([header.buffer as ArrayBuffer, pcmSlice], { type: 'audio/wav' });
    parts.push({
      blob: chunkBlob,
      mimeType: 'audio/wav',
      durationSec: Math.max(1, sliceLen / byteRate),
      offsetFromStartSec: relStart / byteRate,
      label: totalParts > 1 ? `${file.name} (deel ${i + 1}/${totalParts})` : file.name,
    });
  }
  return parts;
}

function downsampleChannelWindow(
  decoded: AudioBuffer,
  startSec: number,
  endSec: number,
  targetRate: number
): Float32Array {
  const srcRate = decoded.sampleRate;
  const numCh = Math.max(1, decoded.numberOfChannels);
  const srcStart = Math.max(0, Math.floor(startSec * srcRate));
  const srcEnd = Math.min(decoded.length, Math.ceil(endSec * srcRate));
  const ratio = srcRate / targetRate;
  const outLen = Math.max(1, Math.floor((srcEnd - srcStart) / ratio));
  const out = new Float32Array(outLen);
  const channels = Array.from({ length: numCh }, (_, c) => decoded.getChannelData(c));

  for (let i = 0; i < outLen; i++) {
    const winStart = srcStart + Math.floor(i * ratio);
    const winEnd = Math.min(srcEnd, Math.max(winStart + 1, srcStart + Math.floor((i + 1) * ratio)));
    let sum = 0;
    let count = 0;
    for (let s = winStart; s < winEnd; s++) {
      let mono = 0;
      for (let c = 0; c < numCh; c++) mono += channels[c][s];
      sum += mono / numCh;
      count++;
    }
    out[i] = count > 0 ? sum / count : 0;
  }
  return out;
}

async function decodeAndSplitToWavChunks(file: File): Promise<PreparedAudioPart[]> {
  const wavSliced = await trySliceLargeWavFile(file);
  if (wavSliced && wavSliced.length > 0) {
    return wavSliced;
  }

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

  // For long recordings (> 45 min), resample chunk-by-chunk directly in JS to avoid OfflineAudioContext memory spikes
  if (decoded.duration > 2700) {
    const totalParts = Math.max(1, Math.ceil(decoded.duration / CHUNK_SECONDS));
    const parts: PreparedAudioPart[] = [];
    for (let i = 0; i < totalParts; i++) {
      const startSec = i * CHUNK_SECONDS;
      const endSec = Math.min(decoded.duration, startSec + CHUNK_SECONDS);
      const samples = downsampleChannelWindow(decoded, startSec, endSec, TARGET_SAMPLE_RATE);
      const durSec = Math.max(1, samples.length / TARGET_SAMPLE_RATE);
      parts.push({
        blob: encodeMonoWav(samples, TARGET_SAMPLE_RATE),
        mimeType: 'audio/wav',
        durationSec: durSec,
        offsetFromStartSec: startSec,
        label: totalParts > 1 ? `${file.name} (deel ${i + 1}/${totalParts})` : file.name,
      });
    }
    return parts;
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

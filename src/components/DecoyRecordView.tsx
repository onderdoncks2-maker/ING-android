import React, { useState, useEffect } from 'react';
import {
  Mic,
  AlignLeft,
  Users,
  Lock,
  Moon,
  Sun,
  MapPin,
  Square,
  Sparkles,
} from 'lucide-react';

interface DecoyRecordViewProps {
  darkMode: boolean;
  onToggleDarkMode: () => void;
  onLock: () => void;
}

export const DecoyRecordView: React.FC<DecoyRecordViewProps> = ({
  darkMode,
  onToggleDarkMode,
  onLock,
}) => {
  const [tab, setTab] = useState<'record' | 'timeline' | 'speakers'>('record');
  const [dummyRecording, setDummyRecording] = useState(false);
  const [dummySeconds, setDummySeconds] = useState(0);

  useEffect(() => {
    let timer: number | null = null;
    if (dummyRecording) {
      timer = window.setInterval(() => {
        setDummySeconds((s) => s + 1);
      }, 1000);
    } else {
      setDummySeconds(0);
    }
    return () => {
      if (timer) clearInterval(timer);
    };
  }, [dummyRecording]);

  const formatTimer = (totalSec: number) => {
    const h = Math.floor(totalSec / 3600);
    const m = Math.floor((totalSec % 3600) / 60);
    const s = totalSec % 60;
    return `${String(h).padStart(2, '0')}:${String(m).padStart(2, '0')}:${String(s).padStart(2, '0')}`;
  };

  return (
    <div className="relative min-h-screen bg-[#F5F5F7] dark:bg-[#000000] text-[#1D1D1F] dark:text-[#F5F5F7] flex flex-col transition-colors duration-300">
      {/* Subtle Ambient Refraction */}
      <div aria-hidden="true" className="pointer-events-none fixed inset-0 overflow-hidden">
        <div className="absolute -top-32 -left-24 h-[420px] w-[420px] rounded-full bg-[#007AFF]/[0.06] dark:bg-[#0A84FF]/[0.1] blur-[95px]" />
        <div className="absolute top-[38%] -right-32 h-[380px] w-[380px] rounded-full bg-[#5AC8FA]/[0.05] dark:bg-[#0A84FF]/[0.06] blur-[110px]" />
      </div>

      {/* Top Bar */}
      <header className="sticky top-0 z-30 h-[52px] lg:h-[64px] liquid-glass-strong border-x-0 border-t-0 pt-safe">
        <div className="max-w-7xl mx-auto h-full px-4 sm:px-6 flex items-center justify-between gap-6">
          <div className="flex items-center gap-2.5 text-lg font-bold tracking-tight text-[#1D1D1F] dark:text-white">
            <img
              src="/mike-drop-logo.png"
              alt="Mike Drop logo"
              className="w-8 h-8 object-contain shrink-0"
            />
            <span>Mike Drop</span>
          </div>

          <div className="flex items-center gap-1.5 shrink-0">
            <button
              type="button"
              onClick={onLock}
              aria-label="Vergrendel app"
              title="Vergrendel app"
              className="min-w-[40px] min-h-[40px] flex items-center justify-center rounded-2xl text-black/65 dark:text-white/75 hover:bg-black/[0.06] dark:hover:bg-white/[0.1] transition-colors cursor-pointer"
            >
              <Lock className="w-4 h-4" />
            </button>
            <button
              type="button"
              onClick={onToggleDarkMode}
              aria-label={darkMode ? 'Licht thema' : 'Donker thema'}
              className="min-w-[40px] min-h-[40px] flex items-center justify-center rounded-2xl text-black/65 dark:text-white/75 hover:bg-black/[0.06] dark:hover:bg-white/[0.1] transition-colors cursor-pointer"
            >
              {darkMode ? <Sun className="w-4 h-4" /> : <Moon className="w-4 h-4" />}
            </button>
          </div>
        </div>
      </header>

      {/* Main Content */}
      <main className="relative z-10 flex-1 w-full max-w-2xl mx-auto px-4 sm:px-6 pt-8 pb-28 flex flex-col items-center">
        {tab === 'record' && (
          <div className="w-full flex flex-col items-center text-center space-y-6">
            {/* Status Pill */}
            <div className="inline-flex items-center gap-2 px-3.5 py-1.5 rounded-full liquid-glass text-xs font-medium text-black/70 dark:text-white/70">
              <span
                className={`w-2 h-2 rounded-full ${
                  dummyRecording ? 'bg-emerald-500 animate-pulse' : 'bg-zinc-400'
                }`}
              />
              <span>{dummyRecording ? 'Opname gestart (standby)' : 'Gereed om op te nemen'}</span>
            </div>

            {/* Timer */}
            <div className="font-mono text-5xl sm:text-6xl font-light tracking-tight text-zinc-900 dark:text-zinc-50 tabular-nums">
              {formatTimer(dummySeconds)}
            </div>

            {/* Flat Waveform */}
            <div className="flex items-center justify-center gap-1.5 h-12 w-full max-w-xs px-4">
              {Array.from({ length: 24 }).map((_, i) => (
                <div
                  key={i}
                  className={`w-1 rounded-full transition-all duration-300 ${
                    dummyRecording
                      ? 'bg-[#007AFF] dark:bg-[#0A84FF]'
                      : 'bg-zinc-300 dark:bg-zinc-700'
                  }`}
                  style={{
                    height: dummyRecording
                      ? `${Math.max(6, (Math.sin(i * 0.7 + dummySeconds * 2) + 1) * 12)}px`
                      : '4px',
                  }}
                />
              ))}
            </div>

            {/* Big Mic Button */}
            <div className="pt-2">
              <button
                type="button"
                onClick={() => setDummyRecording((prev) => !prev)}
                className={`w-28 h-28 sm:w-32 sm:h-32 rounded-full flex flex-col items-center justify-center shadow-lg transition-transform active:scale-95 cursor-pointer ${
                  dummyRecording
                    ? 'bg-rose-500 hover:bg-rose-600 text-white'
                    : 'bg-[#007AFF] hover:bg-[#0069D9] dark:bg-[#0A84FF] dark:hover:bg-[#0070E0] text-white'
                }`}
              >
                {dummyRecording ? (
                  <>
                    <Square className="w-8 h-8 fill-current" />
                    <span className="text-xs font-semibold mt-1.5">Stop</span>
                  </>
                ) : (
                  <>
                    <Mic className="w-9 h-9 stroke-[1.8]" />
                    <span className="text-xs font-semibold mt-1.5">Opnemen</span>
                  </>
                )}
              </button>
            </div>

            {/* Device & Location Info Card */}
            <div className="w-full mt-4 rounded-3xl liquid-glass p-4 text-left space-y-2 text-xs text-black/60 dark:text-white/60">
              <div className="flex items-center justify-between">
                <span className="font-medium text-black/80 dark:text-white/80">Microfoon</span>
                <span>Ingebouwde microfoon (standaard)</span>
              </div>
              <div className="flex items-center justify-between">
                <span className="font-medium text-black/80 dark:text-white/80">Locatie</span>
                <span className="inline-flex items-center gap-1">
                  <MapPin className="w-3 h-3 text-[#007AFF]" />
                  <span>Locatie bepalen op achtergrond</span>
                </span>
              </div>
              <div className="flex items-center justify-between">
                <span className="font-medium text-black/80 dark:text-white/80">Opslag</span>
                <span>Lokaal versleuteld op apparaat</span>
              </div>
            </div>

            <p className="text-[11px] text-zinc-400 dark:text-zinc-500 max-w-sm">
              Druk op de knop om een nieuwe opname te starten. Gesprekken worden automatisch uitschreven en bewaard op dit toestel.
            </p>
          </div>
        )}

        {tab === 'timeline' && (
          <div className="w-full text-center py-16 space-y-3">
            <div className="w-12 h-12 rounded-2xl liquid-glass mx-auto flex items-center justify-center text-zinc-400">
              <AlignLeft className="w-6 h-6" />
            </div>
            <h2 className="text-base font-semibold text-zinc-900 dark:text-zinc-100">
              Geen opnames voor vandaag
            </h2>
            <p className="text-xs text-zinc-500 dark:text-zinc-400 max-w-xs mx-auto">
              Start een opname via het opnamescherm. Zodra je klaar bent verschijnt het uitgeschreven gesprek hier in de tijdlijn.
            </p>
          </div>
        )}

        {tab === 'speakers' && (
          <div className="w-full text-center py-16 space-y-3">
            <div className="w-12 h-12 rounded-2xl liquid-glass mx-auto flex items-center justify-center text-zinc-400">
              <Users className="w-6 h-6" />
            </div>
            <h2 className="text-base font-semibold text-zinc-900 dark:text-zinc-100">
              Nog geen sprekers geregistreerd
            </h2>
            <p className="text-xs text-zinc-500 dark:text-zinc-400 max-w-xs mx-auto">
              Tijdens opnames herkent Mike Drop automatisch verschillende sprekers en bouwt hier hun profiel op.
            </p>
          </div>
        )}
      </main>

      {/* Bottom Nav Bar */}
      <nav
        aria-label="Decoy navigatie"
        className="fixed bottom-0 left-0 right-0 z-40 liquid-glass-strong border-x-0 border-b-0 pb-safe"
      >
        <div className="max-w-md mx-auto grid grid-cols-3 items-center h-16">
          <button
            type="button"
            onClick={() => setTab('record')}
            className={`flex flex-col items-center justify-center gap-1 transition-colors cursor-pointer ${
              tab === 'record'
                ? 'text-[#007AFF] dark:text-[#0A84FF]'
                : 'text-black/45 dark:text-white/45'
            }`}
          >
            <Mic className="w-5 h-5" />
            <span className="text-[11px] font-medium">Opnemen</span>
          </button>
          <button
            type="button"
            onClick={() => setTab('timeline')}
            className={`flex flex-col items-center justify-center gap-1 transition-colors cursor-pointer ${
              tab === 'timeline'
                ? 'text-[#007AFF] dark:text-[#0A84FF]'
                : 'text-black/45 dark:text-white/45'
            }`}
          >
            <AlignLeft className="w-5 h-5" />
            <span className="text-[11px] font-medium">Tijdlijn</span>
          </button>
          <button
            type="button"
            onClick={() => setTab('speakers')}
            className={`flex flex-col items-center justify-center gap-1 transition-colors cursor-pointer ${
              tab === 'speakers'
                ? 'text-[#007AFF] dark:text-[#0A84FF]'
                : 'text-black/45 dark:text-white/45'
            }`}
          >
            <Users className="w-5 h-5" />
            <span className="text-[11px] font-medium">Sprekers</span>
          </button>
        </div>
      </nav>
    </div>
  );
};

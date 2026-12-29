import React, { useCallback, useEffect, useState } from 'react';
import { Delete, ShieldCheck } from 'lucide-react';
import { savePin, verifyPin } from '../lib/pinLock';

const PIN_LENGTH = 5;

const KEYPAD_ROWS: Array<Array<{ digit: string; letters: string }>> = [
  [
    { digit: '1', letters: '' },
    { digit: '2', letters: 'ABC' },
    { digit: '3', letters: 'DEF' },
  ],
  [
    { digit: '4', letters: 'GHI' },
    { digit: '5', letters: 'JKL' },
    { digit: '6', letters: 'MNO' },
  ],
  [
    { digit: '7', letters: 'PQRS' },
    { digit: '8', letters: 'TUV' },
    { digit: '9', letters: 'WXYZ' },
  ],
];

interface PinLockScreenProps {
  mode: 'unlock' | 'setup' | 'change';
  isRecordingActive?: boolean;
  titleOverride?: string;
  subtitleOverride?: string;
  onSuccess: () => void;
  onCancel?: () => void;
}

export const PinLockScreen: React.FC<PinLockScreenProps> = ({
  mode,
  isRecordingActive = false,
  titleOverride,
  subtitleOverride,
  onSuccess,
  onCancel,
}) => {
  const [step, setStep] = useState<'verifyOld' | 'enterNew' | 'confirmNew' | 'unlock'>(
    mode === 'unlock' ? 'unlock' : mode === 'change' ? 'verifyOld' : 'enterNew'
  );
  const [digits, setDigits] = useState('');
  const [pendingNewPin, setPendingNewPin] = useState('');
  const [errorMsg, setErrorMsg] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  const handleComplete = useCallback(
    async (entered: string) => {
      setBusy(true);
      setErrorMsg(null);
      try {
        if (step === 'unlock') {
          const ok = await verifyPin(entered);
          if (ok) {
            setDigits('');
            onSuccess();
          } else {
            setErrorMsg('Onjuiste code. Probeer opnieuw.');
            window.setTimeout(() => setDigits(''), 220);
          }
          return;
        }

        if (step === 'verifyOld') {
          const ok = await verifyPin(entered);
          if (ok) {
            setDigits('');
            setStep('enterNew');
          } else {
            setErrorMsg('Huidige code klopt niet.');
            window.setTimeout(() => setDigits(''), 220);
          }
          return;
        }

        if (step === 'enterNew') {
          setPendingNewPin(entered);
          setDigits('');
          setStep('confirmNew');
          return;
        }

        if (step === 'confirmNew') {
          if (entered !== pendingNewPin) {
            setErrorMsg('Codes komen niet overeen. Kies opnieuw.');
            setPendingNewPin('');
            setDigits('');
            setStep('enterNew');
            return;
          }
          await savePin(entered, true);
          setDigits('');
          onSuccess();
        }
      } finally {
        setBusy(false);
      }
    },
    [onSuccess, pendingNewPin, step]
  );

  const pressDigit = useCallback(
    (d: string) => {
      if (busy) return;
      setErrorMsg(null);
      setDigits((prev) => {
        if (prev.length >= PIN_LENGTH) return prev;
        const next = prev + d;
        if (next.length === PIN_LENGTH) {
          void handleComplete(next);
        }
        return next;
      });
    },
    [busy, handleComplete]
  );

  const pressBackspace = useCallback(() => {
    if (busy) return;
    setErrorMsg(null);
    setDigits((prev) => prev.slice(0, -1));
  }, [busy]);

  // Support physical keyboard input (Chromebook / desktop)
  useEffect(() => {
    const onKeyDown = (e: KeyboardEvent) => {
      if (e.key >= '0' && e.key <= '9') {
        e.preventDefault();
        pressDigit(e.key);
      } else if (e.key === 'Backspace') {
        e.preventDefault();
        pressBackspace();
      } else if (e.key === 'Escape' && onCancel) {
        onCancel();
      }
    };
    window.addEventListener('keydown', onKeyDown);
    return () => window.removeEventListener('keydown', onKeyDown);
  }, [onCancel, pressBackspace, pressDigit]);

  const title =
    titleOverride ||
    (step === 'unlock'
      ? 'Voer je toegangscode in'
      : step === 'verifyOld'
      ? 'Huidige code invoeren'
      : step === 'enterNew'
      ? 'Kies een 5-cijferige code'
      : 'Bevestig je nieuwe code');

  const subtitle =
    subtitleOverride ||
    (step === 'unlock'
      ? isRecordingActive
        ? 'Opname loopt op de achtergrond gewoon door.'
        : 'Daglog is vergrendeld.'
      : step === 'confirmNew'
      ? 'Voer dezelfde 5 cijfers nog een keer in.'
      : 'Deze code wordt versleuteld lokaal bewaard.');

  return (
    <div className="fixed inset-0 z-50 bg-[#060608] text-zinc-100 flex flex-col items-center justify-between px-6 py-10 pt-safe pb-safe select-none">
      {/* Top Emblem & Title */}
      <div className="flex flex-col items-center mt-6 sm:mt-10">
        <div className="w-16 h-16 rounded-2xl bg-[#0B0B0E] border border-zinc-800/90 flex items-center justify-center shadow-lg shadow-black/40">
          <svg viewBox="0 0 64 64" className="w-10 h-10" aria-hidden="true">
            <polygon points="32,8 52,32 32,56 12,32" fill="#FF6200" />
            <polygon points="32,19 43,32 32,45 21,32" fill="#0B0B0E" />
            <circle cx="32" cy="32" r="4.8" fill="#FF6200" />
          </svg>
        </div>

        <h1 className="mt-6 text-lg font-semibold tracking-tight text-zinc-100 text-center">
          {title}
        </h1>
        <p className="mt-1.5 text-xs text-zinc-400 text-center max-w-xs">
          {subtitle}
        </p>

        {/* 5 Circular PIN Indicator Dots */}
        <div
          className="mt-8 flex items-center justify-center gap-4"
          aria-label={`${digits.length} van ${PIN_LENGTH} cijfers ingevuld`}
        >
          {Array.from({ length: PIN_LENGTH }).map((_, i) => {
            const filled = i < digits.length;
            return (
              <span
                key={i}
                className={`w-3.5 h-3.5 rounded-full border-2 transition-all duration-150 ${
                  filled
                    ? 'bg-[#FF6200] border-[#FF6200] scale-110'
                    : errorMsg
                    ? 'border-red-500/80 bg-transparent'
                    : 'border-[#FF6200]/75 bg-transparent'
                }`}
              />
            );
          })}
        </div>

        <div className="mt-4 h-5 text-xs font-medium text-center">
          {errorMsg ? (
            <span className="text-red-400">{errorMsg}</span>
          ) : (
            <span className="text-transparent" aria-hidden="true">
              .
            </span>
          )}
        </div>
      </div>

      {/* Numeric Keypad */}
      <div className="w-full max-w-[300px] mb-2">
        <div className="grid grid-cols-3 gap-y-3 gap-x-6">
          {KEYPAD_ROWS.flat().map((key) => (
            <button
              key={key.digit}
              type="button"
              onClick={() => pressDigit(key.digit)}
              className="h-[68px] flex flex-col items-center justify-center rounded-2xl active:bg-zinc-900 hover:bg-zinc-900/60 transition-colors cursor-pointer focus-visible:outline-2 focus-visible:outline-[#FF6200]"
            >
              <span className="text-[32px] leading-none font-normal text-[#FF6200] tabular-nums">
                {key.digit}
              </span>
              <span className="mt-1 text-[10px] font-medium tracking-[0.16em] text-zinc-500 min-h-[12px]">
                {key.letters}
              </span>
            </button>
          ))}

          {/* Bottom Row */}
          <div className="h-[68px] flex items-center justify-center">
            {onCancel ? (
              <button
                type="button"
                onClick={onCancel}
                className="px-3 py-2 text-xs font-medium text-zinc-400 hover:text-zinc-200 cursor-pointer"
              >
                Annuleer
              </button>
            ) : (
              <ShieldCheck className="w-6 h-6 text-[#FF6200]/70" aria-hidden="true" />
            )}
          </div>

          <button
            type="button"
            onClick={() => pressDigit('0')}
            className="h-[68px] flex flex-col items-center justify-center rounded-2xl active:bg-zinc-900 hover:bg-zinc-900/60 transition-colors cursor-pointer focus-visible:outline-2 focus-visible:outline-[#FF6200]"
          >
            <span className="text-[32px] leading-none font-normal text-[#FF6200] tabular-nums">
              0
            </span>
          </button>

          <button
            type="button"
            onClick={pressBackspace}
            aria-label="Verwijder laatste cijfer"
            className="h-[68px] flex items-center justify-center rounded-2xl active:bg-zinc-900 hover:bg-zinc-900/60 text-[#FF6200] transition-colors cursor-pointer focus-visible:outline-2 focus-visible:outline-[#FF6200]"
          >
            <Delete className="w-6 h-6 stroke-[1.75]" />
          </button>
        </div>
      </div>
    </div>
  );
};

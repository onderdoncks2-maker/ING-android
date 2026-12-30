import React, { useCallback, useEffect, useState } from 'react';
import { Delete, Fingerprint, ShieldCheck } from 'lucide-react';
import {
  CODE1_LENGTH,
  CODE2_LENGTH,
  savePins,
  verifyCode1,
  verifyCode2,
} from '../lib/pinLock';

type PinStep =
  | 'unlock1'
  | 'unlock2'
  | 'verifyOld1'
  | 'verifyOld2'
  | 'newCode1'
  | 'confirmCode1'
  | 'newCode2'
  | 'confirmCode2';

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
  biometricAvailable?: boolean;
  onBiometricUnlock?: () => Promise<{ ok: boolean; error?: string }>;
  titleOverride?: string;
  subtitleOverride?: string;
  onSuccess: () => void;
  onCancel?: () => void;
}

function lengthForStep(step: PinStep): number {
  return step.endsWith('2') ? CODE2_LENGTH : CODE1_LENGTH;
}

export const PinLockScreen: React.FC<PinLockScreenProps> = ({
  mode,
  isRecordingActive = false,
  biometricAvailable = false,
  onBiometricUnlock,
  titleOverride,
  subtitleOverride,
  onSuccess,
  onCancel,
}) => {
  const [step, setStep] = useState<PinStep>(
    mode === 'unlock' ? 'unlock1' : mode === 'change' ? 'verifyOld1' : 'newCode1'
  );
  const [digits, setDigits] = useState('');
  const [pendingCode1, setPendingCode1] = useState('');
  const [pendingCode2, setPendingCode2] = useState('');
  const [errorMsg, setErrorMsg] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  const activeLength = lengthForStep(step);

  const handleComplete = useCallback(
    async (entered: string) => {
      setBusy(true);
      setErrorMsg(null);
      try {
        if (step === 'unlock1') {
          if (await verifyCode1(entered)) {
            setDigits('');
            setStep('unlock2');
          } else {
            setErrorMsg('Code 1 is onjuist. Probeer opnieuw.');
            window.setTimeout(() => setDigits(''), 220);
          }
          return;
        }

        if (step === 'unlock2') {
          if (await verifyCode2(entered)) {
            setDigits('');
            onSuccess();
          } else {
            setErrorMsg('Code 2 is onjuist. Begin opnieuw bij code 1.');
            window.setTimeout(() => {
              setDigits('');
              setStep('unlock1');
            }, 300);
          }
          return;
        }

        if (step === 'verifyOld1') {
          if (await verifyCode1(entered)) {
            setDigits('');
            setStep('verifyOld2');
          } else {
            setErrorMsg('Huidige code 1 klopt niet.');
            window.setTimeout(() => setDigits(''), 220);
          }
          return;
        }

        if (step === 'verifyOld2') {
          if (await verifyCode2(entered)) {
            setDigits('');
            setStep('newCode1');
          } else {
            setErrorMsg('Huidige code 2 klopt niet. Begin opnieuw bij code 1.');
            window.setTimeout(() => {
              setDigits('');
              setStep('verifyOld1');
            }, 300);
          }
          return;
        }

        if (step === 'newCode1') {
          setPendingCode1(entered);
          setDigits('');
          setStep('confirmCode1');
          return;
        }

        if (step === 'confirmCode1') {
          if (entered !== pendingCode1) {
            setErrorMsg('Code 1 komt niet overeen. Kies opnieuw.');
            setPendingCode1('');
            setDigits('');
            setStep('newCode1');
            return;
          }
          setDigits('');
          setStep('newCode2');
          return;
        }

        if (step === 'newCode2') {
          setPendingCode2(entered);
          setDigits('');
          setStep('confirmCode2');
          return;
        }

        if (step === 'confirmCode2') {
          if (entered !== pendingCode2) {
            setErrorMsg('Code 2 komt niet overeen. Kies opnieuw.');
            setPendingCode2('');
            setDigits('');
            setStep('newCode2');
            return;
          }
          await savePins(pendingCode1, entered, true);
          setDigits('');
          onSuccess();
        }
      } finally {
        setBusy(false);
      }
    },
    [onSuccess, pendingCode1, pendingCode2, step]
  );

  const pressDigit = useCallback(
    (d: string) => {
      if (busy) return;
      setErrorMsg(null);
      setDigits((prev) => {
        if (prev.length >= activeLength) return prev;
        const next = prev + d;
        if (next.length === activeLength) {
          void handleComplete(next);
        }
        return next;
      });
    },
    [activeLength, busy, handleComplete]
  );

  const pressBackspace = useCallback(() => {
    if (busy) return;
    setErrorMsg(null);
    setDigits((prev) => prev.slice(0, -1));
  }, [busy]);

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

  const stepBadge =
    step.endsWith('2') ? 'Stap 2 van 2 · 8 cijfers' : 'Stap 1 van 2 · 6 cijfers';

  const title =
    titleOverride ||
    (step === 'unlock1'
      ? 'Voer code 1 in (6 cijfers)'
      : step === 'unlock2'
      ? 'Voer code 2 in (8 cijfers)'
      : step === 'verifyOld1'
      ? 'Huidige code 1 invoeren'
      : step === 'verifyOld2'
      ? 'Huidige code 2 invoeren'
      : step === 'newCode1'
      ? 'Kies code 1 (6 cijfers)'
      : step === 'confirmCode1'
      ? 'Bevestig code 1 (6 cijfers)'
      : step === 'newCode2'
      ? 'Kies code 2 (8 cijfers)'
      : 'Bevestig code 2 (8 cijfers)');

  const subtitle =
    subtitleOverride ||
    (step === 'unlock1' || step === 'unlock2'
      ? isRecordingActive
        ? 'Opname loopt op de achtergrond gewoon door.'
        : biometricAvailable
        ? 'Gebruik je vingerafdruk of voer beide codes in.'
        : 'Beide codes zijn nodig om Daglog te openen.'
      : step === 'confirmCode1' || step === 'confirmCode2'
      ? `Voer dezelfde ${activeLength} cijfers nog een keer in.`
      : 'Beide codes worden versleuteld lokaal bewaard.');

  const handleBiometricClick = useCallback(async () => {
    if (!onBiometricUnlock || busy) return;
    setBusy(true);
    setErrorMsg(null);
    try {
      const res = await onBiometricUnlock();
      if (res.ok) {
        onSuccess();
      } else if (res.error) {
        setErrorMsg(res.error);
      }
    } finally {
      setBusy(false);
    }
  }, [busy, onBiometricUnlock, onSuccess]);

  return (
    <div className="fixed inset-0 z-50 bg-[#F5F5F7]/92 dark:bg-[#000000]/94 backdrop-blur-2xl text-[#1D1D1F] dark:text-[#F5F5F7] flex flex-col items-center justify-between px-6 py-10 pt-safe pb-safe select-none">
      {/* Top Emblem & Title */}
      <div className="flex flex-col items-center mt-5 sm:mt-8">
        <img
          src="/assets/aistudio/image_5a6deb32.png"
          alt="Daglog logo"
          className="w-16 h-16 rounded-2xl shadow-lg shadow-black/40 border border-white/15 object-cover"
        />

        <span className="mt-5 text-[11px] font-medium tracking-wider uppercase text-[#007AFF] dark:text-[#0A84FF]">
          {stepBadge}
        </span>
        <h1 className="mt-1.5 text-lg font-semibold tracking-tight text-[#1D1D1F] dark:text-[#F5F5F7] text-center">
          {title}
        </h1>
        <p className="mt-1.5 text-xs text-black/55 dark:text-white/55 text-center max-w-xs">
          {subtitle}
        </p>

        {/* 6 or 8 Circular PIN Indicator Dots */}
        <div
          className="mt-7 flex items-center justify-center gap-2.5 sm:gap-3.5"
          aria-label={`${digits.length} van ${activeLength} cijfers ingevuld`}
        >
          {Array.from({ length: activeLength }).map((_, i) => {
            const filled = i < digits.length;
            return (
              <span
                key={`${step}-${i}`}
                className={`w-3.5 h-3.5 rounded-full border-2 transition-all duration-150 ${
                  filled
                    ? 'bg-[#007AFF] border-[#007AFF] dark:bg-[#0A84FF] dark:border-[#0A84FF] scale-110'
                    : errorMsg
                    ? 'border-[#FF3B30] bg-transparent'
                    : 'border-[#007AFF]/60 dark:border-[#0A84FF]/60 bg-transparent'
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
              className="h-[68px] flex flex-col items-center justify-center rounded-2xl active:bg-black/[0.08] hover:bg-black/[0.04] dark:active:bg-white/[0.12] dark:hover:bg-white/[0.06] transition-colors cursor-pointer focus-visible:outline-2 focus-visible:outline-[#007AFF] dark:focus-visible:outline-[#0A84FF]"
            >
              <span className="text-[32px] leading-none font-normal text-[#007AFF] dark:text-[#0A84FF] tabular-nums">
                {key.digit}
              </span>
              <span className="mt-1 text-[10px] font-medium tracking-[0.16em] text-black/40 dark:text-white/40 min-h-[12px]">
                {key.letters}
              </span>
            </button>
          ))}

          <div className="h-[68px] flex items-center justify-center">
            {onCancel ? (
              <button
                type="button"
                onClick={onCancel}
                className="px-3 py-2 text-xs font-medium text-black/55 dark:text-white/60 hover:text-[#1D1D1F] dark:hover:text-white cursor-pointer"
              >
                Annuleer
              </button>
            ) : mode === 'unlock' && biometricAvailable && onBiometricUnlock ? (
              <button
                type="button"
                onClick={() => void handleBiometricClick()}
                disabled={busy}
                aria-label="Ontgrendel met vingerafdruk"
                title="Ontgrendel met vingerafdruk"
                className="w-14 h-14 rounded-full bg-[#007AFF]/12 hover:bg-[#007AFF]/20 dark:bg-[#0A84FF]/15 dark:hover:bg-[#0A84FF]/25 text-[#007AFF] dark:text-[#0A84FF] flex items-center justify-center transition-colors cursor-pointer disabled:opacity-50"
              >
                <Fingerprint className="w-7 h-7 stroke-[1.75]" />
              </button>
            ) : (
              <ShieldCheck className="w-6 h-6 text-[#007AFF]/70 dark:text-[#0A84FF]/70" aria-hidden="true" />
            )}
          </div>

          <button
            type="button"
            onClick={() => pressDigit('0')}
            className="h-[68px] flex flex-col items-center justify-center rounded-2xl active:bg-black/[0.08] hover:bg-black/[0.04] dark:active:bg-white/[0.12] dark:hover:bg-white/[0.06] transition-colors cursor-pointer focus-visible:outline-2 focus-visible:outline-[#007AFF] dark:focus-visible:outline-[#0A84FF]"
          >
            <span className="text-[32px] leading-none font-normal text-[#007AFF] dark:text-[#0A84FF] tabular-nums">
              0
            </span>
          </button>

          <button
            type="button"
            onClick={pressBackspace}
            aria-label="Verwijder laatste cijfer"
            className="h-[68px] flex items-center justify-center rounded-2xl active:bg-black/[0.08] hover:bg-black/[0.04] dark:active:bg-white/[0.12] dark:hover:bg-white/[0.06] text-[#007AFF] dark:text-[#0A84FF] transition-colors cursor-pointer focus-visible:outline-2 focus-visible:outline-[#007AFF] dark:focus-visible:outline-[#0A84FF]"
          >
            <Delete className="w-6 h-6 stroke-[1.75]" />
          </button>
        </div>
      </div>
    </div>
  );
};

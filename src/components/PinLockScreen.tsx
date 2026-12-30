import React, { useCallback, useEffect, useState } from 'react';
import { Delete, Fingerprint, ShieldCheck } from 'lucide-react';
import {
  DECOY_PIN,
  isDecoyPin,
  PIN_LENGTH,
  savePin,
  verifyPin,
} from '../lib/pinLock';

type PinStep = 'unlock' | 'verifyOld' | 'newCode' | 'confirmCode';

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
  onDecoyUnlock?: () => void;
  onCancel?: () => void;
}

export const PinLockScreen: React.FC<PinLockScreenProps> = ({
  mode,
  isRecordingActive = false,
  biometricAvailable = false,
  onBiometricUnlock,
  titleOverride,
  subtitleOverride,
  onSuccess,
  onDecoyUnlock,
  onCancel,
}) => {
  const [step, setStep] = useState<PinStep>(
    mode === 'unlock' ? 'unlock' : mode === 'change' ? 'verifyOld' : 'newCode'
  );
  const [digits, setDigits] = useState('');
  const [pendingCode, setPendingCode] = useState('');
  const [errorMsg, setErrorMsg] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  const activeLength = PIN_LENGTH;

  const handleComplete = useCallback(
    async (entered: string) => {
      setBusy(true);
      setErrorMsg(null);
      try {
        if (step === 'unlock') {
          // Decoy pin 123456 opens decoy idle recording page
          if (isDecoyPin(entered)) {
            setDigits('');
            if (onDecoyUnlock) {
              onDecoyUnlock();
            } else {
              onSuccess();
            }
            return;
          }

          if (await verifyPin(entered)) {
            setDigits('');
            onSuccess();
          } else {
            setErrorMsg('Pincode is onjuist. Probeer opnieuw.');
            window.setTimeout(() => setDigits(''), 220);
          }
          return;
        }

        if (step === 'verifyOld') {
          if (await verifyPin(entered)) {
            setDigits('');
            setStep('newCode');
          } else {
            setErrorMsg('Huidige pincode klopt niet.');
            window.setTimeout(() => setDigits(''), 220);
          }
          return;
        }

        if (step === 'newCode') {
          if (entered === DECOY_PIN) {
            setErrorMsg('123456 is gereserveerd als decoy code. Kies een andere pincode.');
            window.setTimeout(() => setDigits(''), 300);
            return;
          }
          setPendingCode(entered);
          setDigits('');
          setStep('confirmCode');
          return;
        }

        if (step === 'confirmCode') {
          if (entered !== pendingCode) {
            setErrorMsg('Pincode komt niet overeen. Kies opnieuw.');
            setPendingCode('');
            setDigits('');
            setStep('newCode');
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
    [onDecoyUnlock, onSuccess, pendingCode, step]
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
    mode === 'setup'
      ? step === 'newCode'
        ? 'Stap 1 van 2 · 6 cijfers'
        : 'Stap 2 van 2 · Bevestigen'
      : mode === 'change'
      ? step === 'verifyOld'
        ? 'Stap 1 van 3 · Huidige code'
        : step === 'newCode'
        ? 'Stap 2 van 3 · Nieuwe code'
        : 'Stap 3 van 3 · Bevestigen'
      : 'Toegangscode · 6 cijfers';

  const title =
    titleOverride ||
    (step === 'unlock'
      ? 'Voer pincode in'
      : step === 'verifyOld'
      ? 'Huidige pincode invoeren'
      : step === 'newCode'
      ? 'Kies pincode (6 cijfers)'
      : 'Bevestig pincode (6 cijfers)');

  const subtitle =
    subtitleOverride ||
    (step === 'unlock'
      ? isRecordingActive
        ? 'Opname loopt op de achtergrond gewoon door.'
        : biometricAvailable
        ? 'Gebruik je vingerafdruk of voer je pincode in.'
        : 'Voer je 6-cijferige pincode in om te openen.'
      : step === 'confirmCode'
      ? 'Voer dezelfde 6 cijfers nog een keer in.'
      : 'Je pincode wordt versleuteld lokaal bewaard.');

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
          src="/mike-drop-logo.png"
          alt="Mike Drop logo"
          className="w-20 h-20 object-contain drop-shadow-[0_6px_18px_rgba(0,0,0,0.65)]"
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

        {/* 6 Circular PIN Indicator Dots */}
        <div
          className="mt-7 flex items-center justify-center gap-3"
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

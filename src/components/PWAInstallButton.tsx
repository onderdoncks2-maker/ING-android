import React, { useState } from 'react';
import { Download, Smartphone, X } from 'lucide-react';
import { usePWAInstall } from '../hooks/usePWAInstall';

interface PWAInstallButtonProps {
  compact?: boolean;
}

export const PWAInstallButton: React.FC<PWAInstallButtonProps> = ({ compact = false }) => {
  const { isInstallable, isInstalled, isIOS, isAndroid, install } = usePWAInstall();
  const [showGuide, setShowGuide] = useState(false);

  if (isInstalled) return null;

  const handleClick = async () => {
    if (isInstallable) {
      await install();
    } else {
      setShowGuide(true);
    }
  };

  return (
    <>
      <button
        type="button"
        onClick={handleClick}
        className={`inline-flex items-center justify-center gap-2 whitespace-nowrap shrink-0 rounded-xl font-medium transition-colors cursor-pointer ${
          compact
            ? 'min-h-[40px] px-3 py-2 text-xs bg-zinc-900 text-white hover:bg-zinc-800 dark:bg-zinc-100 dark:text-zinc-900 dark:hover:bg-zinc-200'
            : 'min-h-[44px] px-4 py-2.5 text-sm bg-zinc-900 text-white hover:bg-zinc-800 dark:bg-zinc-100 dark:text-zinc-900 dark:hover:bg-zinc-200'
        }`}
      >
        {isInstallable ? <Download className="w-4 h-4" /> : <Smartphone className="w-4 h-4" />}
        <span>{compact ? 'Installeer' : 'Zet op telefoon'}</span>
      </button>

      {showGuide && (
        <div
          className="fixed inset-0 z-50 flex items-end sm:items-center justify-center bg-black/50 backdrop-blur-xs p-0 sm:p-4"
          onClick={() => setShowGuide(false)}
        >
          <div
            className="w-full sm:max-w-md rounded-t-3xl sm:rounded-2xl bg-white dark:bg-zinc-900 p-6 shadow-xl"
            onClick={(e) => e.stopPropagation()}
          >
            <div className="w-10 h-1 bg-zinc-300 dark:bg-zinc-700 rounded-full mx-auto mb-4 sm:hidden" />
            <div className="flex items-start justify-between gap-4">
              <div>
                <h3 className="text-lg font-semibold text-zinc-900 dark:text-zinc-100">
                  Daglog installeren op {isIOS ? 'iPhone' : 'Android'}
                </h3>
                <p className="mt-1 text-sm text-zinc-500 dark:text-zinc-400">
                  Draai Daglog als losse app op je startscherm met offline wachtrij.
                </p>
              </div>
              <button
                type="button"
                onClick={() => setShowGuide(false)}
                className="min-w-[40px] min-h-[40px] flex items-center justify-center rounded-xl text-zinc-500 hover:bg-zinc-100 dark:hover:bg-zinc-800 cursor-pointer"
                aria-label="Sluiten"
              >
                <X className="w-5 h-5" />
              </button>
            </div>

            {isIOS ? (
              <ol className="mt-5 space-y-3 text-sm text-zinc-700 dark:text-zinc-300">
                <li>1. Tik onderaan in Safari op het <strong>Deel-icoon</strong>.</li>
                <li>2. Scroll naar beneden en kies <strong>Zet op beginscherm</strong>.</li>
                <li>3. Tik rechtsboven op <strong>Voeg toe</strong>.</li>
              </ol>
            ) : (
              <ol className="mt-5 space-y-3 text-sm text-zinc-700 dark:text-zinc-300">
                <li>1. Open deze pagina in <strong>Chrome</strong> op Android{isAndroid ? ' (huidige browser)' : ''}.</li>
                <li>2. Tik rechtsboven op het menu <strong>⋮</strong>.</li>
                <li>3. Kies <strong>App installeren</strong> of <strong>Toevoegen aan startscherm</strong>.</li>
              </ol>
            )}

            <div className="mt-5 rounded-xl bg-[#F7F7F5] dark:bg-zinc-800/70 p-3.5 text-xs text-zinc-600 dark:text-zinc-300 leading-relaxed">
              Tip voor hele dagen opnemen: zet <strong>Scherm wakker houden</strong> aan in Daglog. Android browsers pauzeren microfoontoegang zodra het scherm volledig vergrendeld wordt.
            </div>

            <button
              type="button"
              onClick={() => setShowGuide(false)}
              className="mt-5 w-full min-h-[44px] rounded-xl bg-zinc-900 text-white dark:bg-zinc-100 dark:text-zinc-900 text-sm font-medium hover:bg-zinc-800 dark:hover:bg-zinc-200 transition-colors cursor-pointer"
            >
              Begrepen
            </button>
          </div>
        </div>
      )}
    </>
  );
};

import { useRef, useState } from 'react';
import { ShieldCheck, UploadCloud, Link2, AlertTriangle, CheckCircle2, ShieldAlert } from 'lucide-react';
import { legalApi } from '../lib/legalApi.js';
import { LinkVerifierPanel } from './LinkVerifierPanel';

const VERDICT_META = {
  CLEAN_RULES: {
    label: 'Sin señales detectadas',
    tone: 'text-emerald-400 border-emerald-400/30 bg-emerald-400/10',
    Icon: CheckCircle2,
  },
  SUSPICIOUS: {
    label: 'Revisar antes de abrir',
    tone: 'text-amber-400 border-amber-400/30 bg-amber-400/10',
    Icon: AlertTriangle,
  },
  BLOCKED: {
    label: 'Archivo bloqueado',
    tone: 'text-rose-400 border-rose-500/30 bg-rose-500/10',
    Icon: ShieldAlert,
  },
};

export function LegalDeskSecurityPanel() {
  const [mode, setMode] = useState('file');
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  const [result, setResult] = useState(null);
  const [isDragging, setIsDragging] = useState(false);
  const inputRef = useRef(null);

  async function handleInspect(file) {
    if (!file || busy) return;
    setBusy(true);
    setError('');
    try {
      const data = await legalApi.inspectDeskFile(file);
      setResult(data);
    } catch (err) {
      setError(err?.message || 'No se pudo completar la inspección del adjunto.');
    } finally {
      setBusy(false);
    }
  }

  const verdictInfo = result ? (VERDICT_META[result.verdict] || VERDICT_META.SUSPICIOUS) : null;

  return (
    <div className="flex-1 min-h-0 overflow-y-auto px-4 sm:px-6 lg:px-8 py-6">
      <div className="w-full max-w-[1180px] mx-auto space-y-6 pb-16">
        <header className="flex flex-wrap items-start justify-between gap-4 border-b border-white/[0.08] pb-4">
          <div className="flex items-center gap-3">
            <span className="inline-flex h-9 w-9 items-center justify-center rounded-lg bg-[#2F6FED]/15 border border-[#2F6FED]/30 text-[#2F6FED]">
              <ShieldCheck className="h-4 w-4" strokeWidth={1.75} />
            </span>
            <div>
              <h1 className="text-lg font-semibold text-white">Seguridad del Despacho</h1>
              <p className="text-xs text-white/60">
                Inspección efímera en memoria de adjuntos y enlaces antes de abrirlos o incorporarlos a un expediente.
              </p>
            </div>
          </div>

          <div
            role="tablist"
            aria-label="Herramientas de Seguridad del Despacho"
            className="inline-flex items-center gap-1 rounded-lg bg-[#141923]/75 border border-white/[0.06] p-1"
          >
            <button
              type="button"
              role="tab"
              aria-selected={mode === 'file'}
              onClick={() => setMode('file')}
              className={`inline-flex items-center gap-1.5 rounded-lg px-3 py-1.5 text-xs font-medium transition-colors cursor-pointer ${
                mode === 'file' ? 'bg-[#2F6FED] text-white' : 'text-white/60 hover:text-white'
              }`}
            >
              <UploadCloud className="h-3.5 w-3.5" strokeWidth={1.75} />
              <span>Inspeccionar adjunto</span>
            </button>
            <button
              type="button"
              role="tab"
              aria-selected={mode === 'link'}
              onClick={() => setMode('link')}
              className={`inline-flex items-center gap-1.5 rounded-lg px-3 py-1.5 text-xs font-medium transition-colors cursor-pointer ${
                mode === 'link' ? 'bg-[#2F6FED] text-white' : 'text-white/60 hover:text-white'
              }`}
            >
              <Link2 className="h-3.5 w-3.5" strokeWidth={1.75} />
              <span>Verificar enlace</span>
            </button>
          </div>
        </header>

        {mode === 'link' ? (
          <LinkVerifierPanel />
        ) : (
          <section className="rounded-2xl bg-[#0F131B]/85 backdrop-blur-md border border-white/[0.07] p-6 space-y-5">
            <div className="flex flex-wrap items-center justify-between gap-2">
              <div className="space-y-1">
                <h2 className="text-sm font-semibold text-white">Inspección efímera de adjuntos</h2>
                <p className="text-xs text-white/55">
                  Valida la firma binaria real y busca macros, scripts embebidos, referencias externas o XXE sin guardar el archivo ni enviarlo a IA externa.
                </p>
              </div>
              <span className="rounded-full border border-white/[0.08] bg-[#141923]/75 px-3 py-1 font-mono text-[11px] text-white/65">
                Zero-Retention · RAM · máx. 25 MiB
              </span>
            </div>

            <input
              ref={inputRef}
              type="file"
              onChange={(e) => {
                const file = e.target.files?.[0];
                if (file) void handleInspect(file);
                e.target.value = '';
              }}
              className="sr-only"
            />

            <div
              role="button"
              tabIndex={0}
              onClick={() => inputRef.current?.click()}
              onKeyDown={(e) => {
                if (e.key === 'Enter' || e.key === ' ') {
                  e.preventDefault();
                  inputRef.current?.click();
                }
              }}
              onDragOver={(e) => {
                e.preventDefault();
                setIsDragging(true);
              }}
              onDragLeave={() => setIsDragging(false)}
              onDrop={(e) => {
                e.preventDefault();
                setIsDragging(false);
                const file = e.dataTransfer?.files?.[0];
                if (file) void handleInspect(file);
              }}
              className={`rounded-xl border border-dashed p-8 text-center transition-colors cursor-pointer ${
                isDragging
                  ? 'border-[#2F6FED] bg-[#2F6FED]/10'
                  : 'border-white/[0.12] hover:border-[#2F6FED]/50 bg-[#141923]/55'
              }`}
            >
              <UploadCloud className="mx-auto h-6 w-6 text-[#2F6FED]" strokeWidth={1.75} />
              <p className="mt-2 text-xs font-medium text-white">
                {busy ? 'Analizando estructura del archivo en memoria…' : 'Arrastra un adjunto o haz clic para seleccionarlo'}
              </p>
              <p className="mt-1 text-[11px] text-white/50">
                PDF, DOCX, XLSX, PPTX, ZIP, PNG o JPEG · El archivo se purga inmediatamente al finalizar.
              </p>
            </div>

            {error && (
              <div role="alert" className="rounded-xl border border-rose-500/30 bg-rose-500/10 px-4 py-3 text-xs text-rose-300">
                {error}
              </div>
            )}

            {result && verdictInfo && (
              <div className="border-t border-white/[0.06] pt-5 space-y-4">
                <div className="flex flex-wrap items-center justify-between gap-3">
                  <span className={`inline-flex items-center gap-1.5 rounded-full border px-3 py-1 text-xs font-medium ${verdictInfo.tone}`}>
                    <verdictInfo.Icon className="h-3.5 w-3.5" strokeWidth={1.75} />
                    <span>{verdictInfo.label}</span>
                  </span>
                  <span className="font-mono text-[11px] text-white/55 tabular-nums">
                    Formato real: {result.detectedFormat} · SHA-256: {String(result.sha256Hash || '').slice(0, 16)}…
                  </span>
                </div>

                <p className="text-xs text-white/80 leading-relaxed">{result.summary}</p>

                {Array.isArray(result.signals) && result.signals.length > 0 && (
                  <ul className="divide-y divide-white/[0.06] border-t border-white/[0.06] pt-2 text-xs text-white/75">
                    {result.signals.map((sig, idx) => (
                      <li key={idx} className="py-2">
                        {sig}
                      </li>
                    ))}
                  </ul>
                )}
              </div>
            )}
          </section>
        )}
      </div>
    </div>
  );
}

export default LegalDeskSecurityPanel;

import { useEffect, useRef, useState } from 'react';
import { ShieldCheck, UploadCloud, Link2, AlertTriangle, CheckCircle2, ShieldAlert, Scale, Download, Search } from 'lucide-react';
import { legalApi } from '../lib/legalApi.js';
import { CONFLICT_ROLE_LABELS } from '../lib/legalPresentation.js';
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

export function LegalDeskSecurityPanel({ authSession } = {}) {
  const isAdmin = authSession?.role === 'ADMIN';
  const [mode, setMode] = useState('file');
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  const [result, setResult] = useState(null);
  const [isDragging, setIsDragging] = useState(false);
  const inputRef = useRef(null);

  const [wallEnabled, setWallEnabled] = useState(false);
  const [wallBusy, setWallBusy] = useState(false);
  const [certificates, setCertificates] = useState([]);
  const [conflictQuery, setConflictQuery] = useState('');
  const [conflictBusy, setConflictBusy] = useState(false);
  const [conflictResult, setConflictResult] = useState(null);
  const [conflictError, setConflictError] = useState('');

  async function refreshConflictsGovernance() {
    setConflictError('');
    try {
      const [settings, certs] = await Promise.all([
        legalApi.conflictSettings(),
        legalApi.conflictCertificates(),
      ]);
      setWallEnabled(Boolean(settings?.ethicalWallHideRestricted));
      setCertificates(Array.isArray(certs) ? certs : []);
    } catch (err) {
      setConflictError(err?.message || 'No se pudo cargar la configuración de conflictos y muralla ética.');
    }
  }

  useEffect(() => {
    if (mode === 'conflicts') {
      void refreshConflictsGovernance();
    }
  }, [mode]);

  async function handleToggleWall() {
    if (!isAdmin || wallBusy) return;
    setWallBusy(true);
    setConflictError('');
    try {
      const updated = await legalApi.updateConflictSettings(!wallEnabled);
      setWallEnabled(Boolean(updated?.ethicalWallHideRestricted));
    } catch (err) {
      setConflictError(err?.message || 'No se pudo actualizar la muralla ética.');
    } finally {
      setWallBusy(false);
    }
  }

  async function handleConflictSearch(event) {
    event.preventDefault();
    const q = conflictQuery.trim();
    if (!q || conflictBusy) return;
    setConflictBusy(true);
    setConflictError('');
    try {
      const res = await legalApi.conflicts({ name: q });
      setConflictResult(res);
      const certs = await legalApi.conflictCertificates();
      setCertificates(Array.isArray(certs) ? certs : []);
    } catch (err) {
      setConflictError(err?.message || 'No se pudo completar la verificación de conflictos.');
    } finally {
      setConflictBusy(false);
    }
  }

  async function handleDownloadCertificate(certificateId) {
    setConflictError('');
    try {
      const cert = await legalApi.downloadConflictCertificate(certificateId);
      const blob = new Blob([JSON.stringify(cert, null, 2)], { type: 'application/json' });
      const url = URL.createObjectURL(blob);
      const anchor = document.createElement('a');
      anchor.href = url;
      anchor.download = `constancia-conflicto-${certificateId}.json`;
      document.body.appendChild(anchor);
      anchor.click();
      anchor.remove();
      URL.revokeObjectURL(url);
    } catch (err) {
      setConflictError(err?.message || 'No se pudo descargar la constancia de conflicto.');
    }
  }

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
            <button
              type="button"
              role="tab"
              aria-selected={mode === 'conflicts'}
              onClick={() => setMode('conflicts')}
              className={`inline-flex items-center gap-1.5 rounded-lg px-3 py-1.5 text-xs font-medium transition-colors cursor-pointer ${
                mode === 'conflicts' ? 'bg-[#2F6FED] text-white' : 'text-white/60 hover:text-white'
              }`}
            >
              <Scale className="h-3.5 w-3.5" strokeWidth={1.75} />
              <span>Conflictos y muralla</span>
            </button>
          </div>
        </header>

        {mode === 'link' ? (
          <LinkVerifierPanel />
        ) : mode === 'conflicts' ? (
          <section className="rounded-2xl bg-[#0F131B]/85 backdrop-blur-md border border-white/[0.07] p-6 space-y-6">
            <div className="flex flex-wrap items-center justify-between gap-4 border-b border-white/[0.06] pb-5">
              <div className="space-y-1 max-w-xl">
                <h2 className="text-sm font-semibold text-white">Muralla ética del despacho</h2>
                <p className="text-xs text-white/55">
                  Cuando está activa, las coincidencias en expedientes sin permiso de lectura se ocultan por completo para evitar inferencias entre equipos.
                </p>
              </div>
              <div className="flex items-center gap-3">
                <span className="text-xs text-white/65">
                  {wallEnabled ? 'Activa' : 'Estándar'}
                </span>
                <button
                  type="button"
                  role="switch"
                  aria-checked={wallEnabled}
                  aria-label="Activar muralla ética del despacho"
                  disabled={!isAdmin || wallBusy}
                  onClick={() => void handleToggleWall()}
                  className={`relative inline-flex h-6 w-11 shrink-0 items-center rounded-full border transition-colors cursor-pointer disabled:opacity-45 disabled:cursor-not-allowed ${
                    wallEnabled
                      ? 'bg-[#2F6FED] border-[#2F6FED]'
                      : 'bg-[#141923] border-white/[0.12]'
                  }`}
                >
                  <span
                    className={`inline-block h-4 w-4 rounded-full bg-white transition-transform ${
                      wallEnabled ? 'translate-x-5' : 'translate-x-1'
                    }`}
                  />
                </button>
              </div>
            </div>

            <form onSubmit={handleConflictSearch} className="space-y-3">
              <div className="space-y-1">
                <h3 className="text-xs font-semibold text-white">Verificar conflicto y emitir constancia</h3>
                <p className="text-xs text-white/55">
                  Consulta clientes, contrapartes y partes adicionales del despacho. La constancia SHA-256 no guarda el nombre consultado en claro.
                </p>
              </div>
              <div className="flex flex-col sm:flex-row gap-2.5">
                <label className="relative flex-1">
                  <span className="sr-only">Nombre o razón social a verificar</span>
                  <Search className="pointer-events-none absolute left-3 top-1/2 -translate-y-1/2 h-4 w-4 text-white/40" strokeWidth={1.75} />
                  <input
                    type="text"
                    maxLength={200}
                    value={conflictQuery}
                    onChange={(e) => setConflictQuery(e.target.value)}
                    placeholder="Nombre completo o razón social (mín. 3 caracteres)"
                    className="w-full rounded-lg bg-[#141923]/75 border border-white/[0.08] focus:border-[#2F6FED] pl-9 pr-3 py-2 text-xs text-white placeholder:text-white/40 focus:outline-none"
                  />
                </label>
                <button
                  type="submit"
                  disabled={conflictBusy || conflictQuery.trim().length < 3}
                  className="inline-flex items-center justify-center gap-1.5 rounded-lg bg-[#2F6FED] hover:bg-[#255ED4] disabled:opacity-45 px-4 py-2 text-xs font-medium text-white transition-colors cursor-pointer shrink-0"
                >
                  <Scale className="h-3.5 w-3.5" strokeWidth={1.75} />
                  <span>{conflictBusy ? 'Verificando…' : 'Verificar conflicto'}</span>
                </button>
              </div>
            </form>

            {conflictError && (
              <div role="alert" className="rounded-xl border border-rose-500/30 bg-rose-500/10 px-4 py-3 text-xs text-rose-300">
                {conflictError}
              </div>
            )}

            {conflictResult && (
              <div className="border-t border-white/[0.06] pt-4 space-y-2.5 text-xs">
                <div className="flex flex-wrap items-center justify-between gap-2">
                  <span className={conflictResult.totalMatches > 0 ? 'font-medium text-amber-300' : 'font-medium text-emerald-400'}>
                    {conflictResult.totalMatches > 0
                      ? `${conflictResult.totalMatches} coincidencia(s) orientativa(s) detectadas`
                      : 'Sin coincidencias detectadas con las reglas actuales'}
                  </span>
                  {conflictResult.certificateSha256 && (
                    <span className="font-mono text-[11px] text-white/55 tabular-nums">
                      SHA-256: {conflictResult.certificateSha256.slice(0, 16)}…
                    </span>
                  )}
                </div>
                {Array.isArray(conflictResult.matches) && conflictResult.matches.length > 0 && (
                  <ul className="divide-y divide-white/[0.06]">
                    {conflictResult.matches.map((m, idx) => (
                      <li key={`${m.code || 'ref'}-${idx}`} className="py-2 text-white/80">
                        <span className="font-medium text-white">{m.code ? `${m.code} · ` : ''}{m.title}</span>
                        <span className="text-white/55">
                          {' '}— {(Array.isArray(m.roles) ? m.roles : []).map(r => CONFLICT_ROLE_LABELS[r] || r).join(', ')}
                        </span>
                      </li>
                    ))}
                  </ul>
                )}
              </div>
            )}

            <div className="border-t border-white/[0.06] pt-5 space-y-3">
              <div className="flex items-center justify-between gap-2">
                <h3 className="text-xs font-semibold text-white">Constancias recientes de verificación</h3>
                <span className="font-mono text-[11px] text-white/45 tabular-nums">
                  {certificates.length} registro(s) · Sin nombres en claro
                </span>
              </div>
              {certificates.length === 0 ? (
                <p className="text-xs text-white/50">
                  Aún no se han emitido constancias de conflicto en este despacho.
                </p>
              ) : (
                <ul className="divide-y divide-white/[0.06]">
                  {certificates.slice(0, 10).map((cert) => (
                    <li key={cert.id} className="flex flex-wrap items-center justify-between gap-3 py-2.5 text-xs">
                      <div className="space-y-0.5 min-w-0">
                        <div className="flex items-center gap-2">
                          <span className="font-mono text-[11px] text-white/85 tabular-nums">
                            {String(cert.certificateSha256 || '').slice(0, 16)}…
                          </span>
                          <span className="rounded-full border border-white/[0.06] bg-[#141923]/75 px-2 py-0.5 text-[11px] text-white/60 tabular-nums">
                            {cert.totalMatches} coincidencia(s)
                          </span>
                          {cert.ethicalWallApplied && (
                            <span className="text-[11px] text-[#60A5FA]">Muralla ética</span>
                          )}
                        </div>
                        {cert.checkedAt && (
                          <p className="text-[11px] text-white/45 tabular-nums">
                            {new Date(cert.checkedAt).toLocaleString('es-CO')}
                          </p>
                        )}
                      </div>
                      <button
                        type="button"
                        onClick={() => void handleDownloadCertificate(cert.id)}
                        className="inline-flex items-center gap-1.5 rounded-lg bg-[#141923] border border-white/[0.08] hover:border-[#2F6FED] px-3 py-1.5 text-[11px] font-medium text-white/85 hover:text-white transition-colors cursor-pointer"
                      >
                        <Download className="h-3.5 w-3.5 text-[#2F6FED]" strokeWidth={1.75} />
                        <span>Descargar JSON</span>
                      </button>
                    </li>
                  ))}
                </ul>
              )}
            </div>
          </section>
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

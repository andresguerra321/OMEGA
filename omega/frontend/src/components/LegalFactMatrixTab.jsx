import { useCallback, useState } from 'react';
import { Scale, AlertTriangle, Plus, Link2 } from 'lucide-react';
import { legalApi } from '../lib/legalApi.js';
import { useLegalData } from '../lib/useLegalData.js';
import { LEGAL_INPUT, LEGAL_PRIMARY } from '../lib/legalPresentation.js';
import { LegalLoadState } from './LegalWorkspacePrimitives';

const EVIDENCE_TYPES = {
  DOCUMENTO_PUBLICO: 'Documento público',
  DOCUMENTO_PRIVADO: 'Documento privado',
  MENSAJE_DIGITAL: 'Mensaje digital',
  CORREO: 'Correo electrónico',
  AUDIO_VIDEO: 'Audio o video',
  TESTIMONIO: 'Testimonio',
  PERITAJE: 'Peritaje',
  OTRO: 'Otro soporte',
};

export function LegalFactMatrixTab({ value, role }) {
  const canWrite = Boolean(value?.canWrite) && ['ADMIN', 'ANALYST'].includes(role);
  const load = useCallback(() => legalApi.matrix(value.id), [value.id]);
  const request = useLegalData(load);

  const [factText, setFactText] = useState('');
  const [evidenceTitle, setEvidenceTitle] = useState('');
  const [evidenceType, setEvidenceType] = useState('DOCUMENTO_PRIVADO');
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');

  async function handleAddFact(e) {
    e.preventDefault();
    if (!canWrite || !factText.trim() || busy) return;
    setBusy(true);
    setError('');
    try {
      await legalApi.createFact(value.id, { statement: factText.trim(), status: 'DRAFT' });
      setFactText('');
      request.reload();
    } catch (err) {
      setError(err?.message || 'No se pudo registrar el hecho.');
    } finally {
      setBusy(false);
    }
  }

  async function handleAddEvidence(e) {
    e.preventDefault();
    if (!canWrite || !evidenceTitle.trim() || busy) return;
    setBusy(true);
    setError('');
    try {
      await legalApi.createEvidence(value.id, { title: evidenceTitle.trim(), evidenceType });
      setEvidenceTitle('');
      request.reload();
    } catch (err) {
      setError(err?.message || 'No se pudo registrar la prueba.');
    } finally {
      setBusy(false);
    }
  }

  return (
    <LegalLoadState request={request} label="Cargando matriz hechos y pruebas…">
      {(data) => {
        const facts = Array.isArray(data.facts) ? data.facts : [];
        const evidence = Array.isArray(data.evidence) ? data.evidence : [];
        const links = Array.isArray(data.links) ? data.links : [];
        const gaps = data.gaps || { factsWithoutEvidence: [], evidenceWithoutFacts: [] };

        return (
          <div className="space-y-6">
            <div className="flex flex-wrap items-center justify-between gap-3 border-b border-white/[0.06] pb-4">
              <div className="flex items-center gap-2.5">
                <span className="inline-flex h-8 w-8 items-center justify-center rounded-lg bg-[#2F6FED]/15 border border-[#2F6FED]/30 text-[#2F6FED]">
                  <Scale className="h-4 w-4" strokeWidth={1.75} />
                </span>
                <div>
                  <h3 className="text-sm font-semibold text-white">Matriz Hechos y Pruebas</h3>
                  <p className="text-xs text-white/55">
                    Relaciona hechos del caso con sus soportes, detecta huecos y revisa alertas orientativas de autenticidad.
                  </p>
                </div>
              </div>
              <div className="flex flex-wrap items-center gap-2 font-mono text-[11px] tabular-nums">
                <span className="rounded-full border border-white/[0.08] bg-[#141923]/75 px-2.5 py-1 text-white/75">
                  {facts.length} hechos · {evidence.length} pruebas · {links.length} vínculos
                </span>
                {(gaps.factsWithoutEvidence?.length > 0 || gaps.evidenceWithoutFacts?.length > 0) && (
                  <span className="inline-flex items-center gap-1 rounded-full border border-amber-400/30 bg-amber-400/10 px-2.5 py-1 text-amber-300">
                    <AlertTriangle className="h-3 w-3" strokeWidth={1.75} />
                    <span>
                      {gaps.factsWithoutEvidence?.length || 0} hechos sin prueba · {gaps.evidenceWithoutFacts?.length || 0} pruebas sin hecho
                    </span>
                  </span>
                )}
              </div>
            </div>

            {error && (
              <p role="alert" className="rounded-xl border border-rose-500/30 bg-rose-500/10 px-4 py-2.5 text-xs text-rose-300">
                {error}
              </p>
            )}

            <div className="grid grid-cols-1 gap-6 lg:grid-cols-2">
              <div className="space-y-3">
                <h4 className="text-xs font-semibold uppercase tracking-wider text-white/60">Hechos relevantes</h4>
                {facts.length === 0 ? (
                  <p className="text-xs text-white/50">Aún no hay hechos registrados en este expediente.</p>
                ) : (
                  <ol className="divide-y divide-white/[0.06]">
                    {facts.map((fact) => {
                      const hasGap = gaps.factsWithoutEvidence?.includes(fact.id);
                      return (
                        <li key={fact.id} className="py-3 space-y-1 text-xs">
                          <div className="flex items-center justify-between gap-2">
                            <span className="font-mono text-[11px] text-white/45 tabular-nums">
                              #{fact.factOrder} · v{fact.version}
                            </span>
                            {hasGap && (
                              <span className="text-[11px] text-amber-300">Sin prueba vinculada</span>
                            )}
                          </div>
                          <p className="text-white/90 leading-relaxed">{fact.statement}</p>
                        </li>
                      );
                    })}
                  </ol>
                )}

                {canWrite && (
                  <form onSubmit={handleAddFact} className="pt-2 space-y-2 border-t border-white/[0.06]">
                    <textarea
                      rows={2}
                      value={factText}
                      onChange={(e) => setFactText(e.target.value)}
                      placeholder="Describe un hecho relevante del expediente…"
                      className={LEGAL_INPUT}
                    />
                    <button type="submit" disabled={busy || !factText.trim()} className={`${LEGAL_PRIMARY} inline-flex items-center gap-1.5 text-xs`}>
                      <Plus className="h-3.5 w-3.5" strokeWidth={1.75} />
                      <span>Agregar hecho</span>
                    </button>
                  </form>
                )}
              </div>

              <div className="space-y-3">
                <h4 className="text-xs font-semibold uppercase tracking-wider text-white/60">Soportes y pruebas</h4>
                {evidence.length === 0 ? (
                  <p className="text-xs text-white/50">Aún no hay pruebas registradas en la matriz.</p>
                ) : (
                  <ul className="divide-y divide-white/[0.06]">
                    {evidence.map((item) => (
                      <li key={item.id} className="py-3 space-y-1.5 text-xs">
                        <div className="flex flex-wrap items-center justify-between gap-2">
                          <span className="font-medium text-white">{item.title}</span>
                          <span className="inline-flex items-center gap-1 font-mono text-[11px] text-white/55">
                            <Link2 className="h-3 w-3 text-[#2F6FED]" strokeWidth={1.75} />
                            <span>{EVIDENCE_TYPES[item.evidenceType] || item.evidenceType}</span>
                          </span>
                        </div>
                        {item.authenticityAlert && (
                          <p className="text-[11px] text-amber-300/90 leading-relaxed">{item.authenticityAlert}</p>
                        )}
                      </li>
                    ))}
                  </ul>
                )}

                {canWrite && (
                  <form onSubmit={handleAddEvidence} className="pt-2 space-y-2 border-t border-white/[0.06]">
                    <input
                      type="text"
                      value={evidenceTitle}
                      onChange={(e) => setEvidenceTitle(e.target.value)}
                      placeholder="Título de la prueba o soporte…"
                      className={LEGAL_INPUT}
                    />
                    <div className="flex flex-wrap gap-2">
                      <select
                        value={evidenceType}
                        onChange={(e) => setEvidenceType(e.target.value)}
                        className={`${LEGAL_INPUT} flex-1 min-w-[180px]`}
                      >
                        {Object.entries(EVIDENCE_TYPES).map(([k, label]) => (
                          <option key={k} value={k}>
                            {label}
                          </option>
                        ))}
                      </select>
                      <button type="submit" disabled={busy || !evidenceTitle.trim()} className={`${LEGAL_PRIMARY} inline-flex items-center gap-1.5 text-xs`}>
                        <Plus className="h-3.5 w-3.5" strokeWidth={1.75} />
                        <span>Agregar prueba</span>
                      </button>
                    </div>
                  </form>
                )}
              </div>
            </div>

            <p className="border-t border-white/[0.06] pt-3 text-[11px] text-white/45">
              {data.disclaimer || 'Matriz de apoyo jurídico; las alertas de autenticidad son orientativas y no sustituyen valoración probatoria jurisdiccional.'}
            </p>
          </div>
        );
      }}
    </LegalLoadState>
  );
}

export default LegalFactMatrixTab;

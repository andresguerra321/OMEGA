import { useCallback, useState } from 'react';
import { ShieldCheck, Lock, Users, Cpu, FileCheck2, Clock, UserPlus, Trash2 } from 'lucide-react';
import { legalApi } from '../lib/legalApi.js';
import { useLegalData } from '../lib/useLegalData.js';
import { LEGAL_ACTIONS } from '../lib/legalActions.js';
import { CASE_CLASSES, CONFLICT_ROLE_LABELS, LEGAL_INPUT } from '../lib/legalPresentation.js';
import { LegalLoadState } from './LegalWorkspacePrimitives';

const AI_MODE_LABELS = {
  LOCAL: 'Procesamiento local',
  EXTERNAL: 'Proveedor externo autorizado',
  UNCONFIGURED: 'Sin proveedor externo configurado',
};

const PARTY_ROLE_OPTIONS = [
  { id: 'OTHER', label: 'Tercero / otra parte' },
  { id: 'CLIENT', label: 'Cliente adicional' },
  { id: 'COUNTERPARTY', label: 'Contraparte adicional' },
];

export function LegalExpedienteSecurityTab({ value, role }) {
  const canEdit = role === 'ADMIN' || role === 'ANALYST';
  const load = useCallback(() => legalApi.securitySummary(value.id), [value.id]);
  const request = useLegalData(load);
  const loadParties = useCallback(() => legalApi.parties(value.id), [value.id]);
  const partiesRequest = useLegalData(loadParties);
  const [partyRole, setPartyRole] = useState('OTHER');
  const [partyName, setPartyName] = useState('');
  const [partyBusy, setPartyBusy] = useState(false);
  const [partyError, setPartyError] = useState('');

  async function handleAddParty(event) {
    event.preventDefault();
    const trimmed = partyName.trim();
    if (!canEdit || !trimmed || partyBusy) return;
    setPartyBusy(true);
    setPartyError('');
    try {
      await legalApi.addParty(value.id, { partyRole, displayName: trimmed });
      setPartyName('');
      partiesRequest.reload();
    } catch (err) {
      setPartyError(err?.message || 'No se pudo registrar la parte adicional.');
    } finally {
      setPartyBusy(false);
    }
  }

  async function handleRemoveParty(partyId) {
    if (!canEdit || partyBusy) return;
    setPartyBusy(true);
    setPartyError('');
    try {
      await legalApi.removeParty(value.id, partyId);
      partiesRequest.reload();
    } catch (err) {
      setPartyError(err?.message || 'No se pudo eliminar la parte adicional.');
    } finally {
      setPartyBusy(false);
    }
  }

  return (
    <LegalLoadState request={request} label="Cargando postura de seguridad del expediente…">
      {(data) => {
        const isolation = data.isolation || {};
        const access = data.access || {};
        const mfa = data.mfa || {};
        const ai = data.aiPrivacy || {};
        const dossier = data.lastDossierExport || {};
        const events = Array.isArray(data.recentAuditEvents) ? data.recentAuditEvents : [];

        return (
          <div className="space-y-6">
            <div className="flex flex-wrap items-center justify-between gap-3 border-b border-white/[0.06] pb-4">
              <div className="flex items-center gap-2.5">
                <span className="inline-flex h-8 w-8 items-center justify-center rounded-lg bg-[#2F6FED]/15 border border-[#2F6FED]/30 text-[#2F6FED]">
                  <ShieldCheck className="h-4 w-4" strokeWidth={1.75} />
                </span>
                <div>
                  <h3 className="text-sm font-semibold text-white">Seguridad del Expediente</h3>
                  <p className="text-xs text-white/55">
                    Resumen de aislamiento, accesos autorizados, modo de IA e integridad de exportaciones.
                  </p>
                </div>
              </div>
              <span className="rounded-full border border-white/[0.08] bg-[#141923]/75 px-3 py-1 font-mono text-[11px] text-white/70">
                Solo metadatos · Zero-Retention
              </span>
            </div>

            <dl className="grid grid-cols-1 gap-x-8 gap-y-5 sm:grid-cols-2 lg:grid-cols-4">
              <div className="space-y-1">
                <dt className="flex items-center gap-1.5 text-xs text-white/50">
                  <Lock className="h-3.5 w-3.5 text-[#2F6FED]" strokeWidth={1.75} />
                  <span>Aislamiento</span>
                </dt>
                <dd className="text-sm font-medium text-white">Despacho y expediente</dd>
                <p className="text-xs text-white/55">
                  Nivel {CASE_CLASSES[isolation.classification] || isolation.classification || 'Confidencial'} · originales no retenidos
                </p>
              </div>

              <div className="space-y-1">
                <dt className="flex items-center gap-1.5 text-xs text-white/50">
                  <Users className="h-3.5 w-3.5 text-[#2F6FED]" strokeWidth={1.75} />
                  <span>Accesos y cobertura 2FA</span>
                </dt>
                <dd className="text-sm font-medium text-white tabular-nums">
                  {access.totalAuthorizedUsers ?? 0} personas · {mfa.coveragePercent ?? 0}% con 2FA
                </dd>
                <p className="text-xs text-white/55 tabular-nums">
                  {access.adminUsers ?? 0} admin · {access.writeGrants ?? 0} edición · {access.readGrants ?? 0} lectura
                </p>
              </div>

              <div className="space-y-1">
                <dt className="flex items-center gap-1.5 text-xs text-white/50">
                  <Cpu className="h-3.5 w-3.5 text-[#2F6FED]" strokeWidth={1.75} />
                  <span>Modo de IA documental</span>
                </dt>
                <dd className="text-sm font-medium text-white">
                  {AI_MODE_LABELS[ai.mode] || ai.mode || 'Local'}
                </dd>
                <p className="text-xs text-white/55 tabular-nums">
                  {ai.policyAccepted
                    ? 'Política aceptada · 0 documentos pendientes'
                    : `${ai.documentsWithoutAiConsent ?? 0} documento(s) sin consentimiento de IA`}
                </p>
              </div>

              <div className="space-y-1">
                <dt className="flex items-center gap-1.5 text-xs text-white/50">
                  <FileCheck2 className="h-3.5 w-3.5 text-[#2F6FED]" strokeWidth={1.75} />
                  <span>Último dossier sellado</span>
                </dt>
                <dd className="text-sm font-medium text-white">
                  {dossier.exported ? `Exportado (${dossier.format || 'PDF'})` : 'Sin exportaciones aún'}
                </dd>
                <p className="font-mono text-[11px] text-white/55 truncate">
                  {dossier.exported && dossier.sha256Hash
                    ? `SHA-256: ${dossier.sha256Hash.slice(0, 16)}…`
                    : 'Exporta el dossier para emitir sello SHA-256'}
                </p>
              </div>
            </dl>

            <div className="border-t border-white/[0.06] pt-4 space-y-3">
              <div className="flex flex-wrap items-center justify-between gap-2">
                <div className="flex items-center gap-2 text-xs font-medium text-white/85">
                  <UserPlus className="h-3.5 w-3.5 text-[#2F6FED]" strokeWidth={1.75} />
                  <span>Partes vinculadas y control de conflictos</span>
                </div>
                <span className="text-[11px] text-white/45">
                  Se consultan automáticamente en cada verificación de conflictos
                </span>
              </div>

              <LegalLoadState request={partiesRequest} label="Cargando partes vinculadas…">
                {(parties) => {
                  const list = Array.isArray(parties) ? parties : [];
                  return (
                    <div className="space-y-3">
                      {list.length === 0 ? (
                        <p className="text-xs text-white/55">
                          Aún no hay partes registradas en este expediente.
                        </p>
                      ) : (
                        <ul className="divide-y divide-white/[0.06]">
                          {list.map((party) => (
                            <li key={party.id} className="flex flex-wrap items-center justify-between gap-2 py-2 text-xs">
                              <div className="flex items-center gap-2.5 min-w-0">
                                <span className="text-white/90 truncate">{party.displayName}</span>
                                <span className="rounded-full border border-white/[0.06] bg-[#141923]/75 px-2 py-0.5 text-[11px] text-white/60">
                                  {CONFLICT_ROLE_LABELS[party.partyRole] || party.partyRole}
                                </span>
                                {party.primary && (
                                  <span className="text-[11px] text-white/40">Ficha principal</span>
                                )}
                              </div>
                              {canEdit && !party.primary && (
                                <button
                                  type="button"
                                  disabled={partyBusy}
                                  onClick={() => void handleRemoveParty(party.id)}
                                  aria-label={`Quitar parte ${party.displayName}`}
                                  className="inline-flex items-center gap-1 rounded-lg px-2 py-1 text-[11px] text-white/55 hover:text-rose-400 transition-colors cursor-pointer disabled:opacity-45"
                                >
                                  <Trash2 className="h-3.5 w-3.5" strokeWidth={1.75} />
                                  <span>Quitar</span>
                                </button>
                              )}
                            </li>
                          ))}
                        </ul>
                      )}

                      {canEdit && (
                        <form onSubmit={handleAddParty} className="flex flex-col sm:flex-row gap-2 pt-1">
                          <select
                            aria-label="Rol de la parte adicional"
                            value={partyRole}
                            onChange={(e) => setPartyRole(e.target.value)}
                            className={`${LEGAL_INPUT} sm:w-48`}
                          >
                            {PARTY_ROLE_OPTIONS.map((opt) => (
                              <option key={opt.id} value={opt.id}>{opt.label}</option>
                            ))}
                          </select>
                          <input
                            type="text"
                            maxLength={200}
                            value={partyName}
                            onChange={(e) => setPartyName(e.target.value)}
                            placeholder="Nombre completo o razón social (ej. Fiduciaria Andina S.A.)"
                            aria-label="Nombre de la parte adicional"
                            className={`${LEGAL_INPUT} flex-1`}
                          />
                          <button
                            type="submit"
                            disabled={partyBusy || !partyName.trim()}
                            className="inline-flex items-center justify-center gap-1.5 rounded-lg bg-[#141923] border border-white/[0.08] hover:border-[#2F6FED] px-3.5 py-2 text-xs font-medium text-white transition-colors cursor-pointer disabled:opacity-45 shrink-0"
                          >
                            <UserPlus className="h-3.5 w-3.5 text-[#2F6FED]" strokeWidth={1.75} />
                            <span>{partyBusy ? 'Guardando…' : 'Añadir parte'}</span>
                          </button>
                        </form>
                      )}
                      {partyError && (
                        <p role="alert" className="text-xs text-rose-400">{partyError}</p>
                      )}
                    </div>
                  );
                }}
              </LegalLoadState>
            </div>

            <div className="border-t border-white/[0.06] pt-4 space-y-3">
              <div className="flex items-center justify-between gap-2">
                <div className="flex items-center gap-2 text-xs font-medium text-white/85">
                  <Clock className="h-3.5 w-3.5 text-[#2F6FED]" strokeWidth={1.75} />
                  <span>Eventos recientes de auditoría del expediente</span>
                </div>
                {dossier.exported && dossier.exportedAt && (
                  <span className="text-[11px] text-white/50 tabular-nums">
                    Último sello: {new Date(dossier.exportedAt).toLocaleString('es-CO')}
                  </span>
                )}
              </div>

              {data.auditEventsRestrictedToAdmin ? (
                <p className="text-xs text-white/55">
                  El detalle de eventos de auditoría está reservado para administradores del despacho.
                </p>
              ) : events.length === 0 ? (
                <p className="text-xs text-white/55">
                  No hay eventos recientes registrados para este expediente.
                </p>
              ) : (
                <ol className="divide-y divide-white/[0.06]">
                  {events.map((ev) => (
                    <li key={ev.id} className="flex flex-wrap items-center justify-between gap-2 py-2.5 text-xs">
                      <div className="min-w-0 space-y-0.5">
                        <span className="text-white/90">{LEGAL_ACTIONS[ev.action] || ev.action}</span>
                        <span className="ml-2 font-mono text-[11px] text-white/45">{ev.resourceType}</span>
                      </div>
                      <div className="flex items-center gap-3 font-mono text-[11px] text-white/50 tabular-nums">
                        {ev.entryHash && <span>{ev.entryHash.slice(0, 12)}…</span>}
                        {ev.createdAt && <time dateTime={ev.createdAt}>{new Date(ev.createdAt).toLocaleString('es-CO')}</time>}
                      </div>
                    </li>
                  ))}
                </ol>
              )}
            </div>

            <p className="border-t border-white/[0.06] pt-3 text-[11px] leading-relaxed text-white/45">
              {data.honestNotice ||
                'Resumen basado en la configuración y registros actuales del despacho; sin señales detectadas con las reglas actuales no garantiza ausencia de amenazas desconocidas.'}
            </p>
          </div>
        );
      }}
    </LegalLoadState>
  );
}

export default LegalExpedienteSecurityTab;

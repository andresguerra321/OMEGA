export const LEGAL_INPUT = 'w-full rounded-lg border border-white/[0.05] bg-[#141923]/75 px-3 py-2 text-sm text-white focus-visible:outline-2 focus-visible:outline-[#2F6FED]';
export const LEGAL_SECONDARY = 'rounded-lg border border-white/[0.07] px-3 py-2 text-sm text-white/80 disabled:opacity-40 focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-white';
export const LEGAL_PRIMARY = 'rounded-lg bg-[#2F6FED] px-4 py-2 text-sm font-medium text-white disabled:opacity-40 focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-white';
export const CASE_STATES = { OPEN: 'Abierto', CLOSED: 'Cerrado', ARCHIVED: 'Archivado' };
export const CASE_CLASSES = { PUBLIC: 'Público', INTERNAL: 'Interno', CONFIDENTIAL: 'Confidencial', RESTRICTED: 'Restringido' };
export const PROCESS_TYPES = {
  CIVIL: 'Civil',
  LABORAL: 'Laboral',
  PENAL: 'Penal',
  FAMILIA: 'Familia',
  ADMINISTRATIVO: 'Administrativo',
  COMERCIAL: 'Comercial',
  OTRO: 'Otro',
};
export const SUGGESTED_STAGES = {
  CIVIL: ['Demanda', 'Admisión', 'Contestación', 'Audiencia inicial', 'Pruebas', 'Alegatos', 'Sentencia', 'Apelación', 'Ejecución'],
  LABORAL: ['Reclamación previa', 'Demanda', 'Conciliación', 'Pruebas', 'Alegatos', 'Sentencia', 'Apelación'],
  PENAL: ['Indagación', 'Imputación', 'Acusación', 'Preparatoria', 'Juicio oral', 'Sentencia', 'Apelación'],
  FAMILIA: ['Conciliación', 'Demanda', 'Medidas provisionales', 'Audiencia', 'Sentencia', 'Seguimiento'],
  ADMINISTRATIVO: ['Vía gubernativa', 'Demanda', 'Audiencia inicial', 'Pruebas', 'Alegatos', 'Sentencia', 'Segunda instancia'],
  COMERCIAL: ['Precontractual', 'Reclamación', 'Arbitraje / Demanda', 'Pruebas', 'Laudo / Sentencia', 'Ejecución'],
  OTRO: ['Inicio', 'Trámite', 'Pruebas', 'Decisión', 'Cierre'],
};
export const CONFLICT_ROLE_LABELS = { CLIENT: 'Cliente', COUNTERPARTY: 'Contraparte', OTHER: 'Otra parte' };
export const DOCUMENT_STATES = { PROCESSING: 'En proceso', INDEXED: 'Listo', FAILED: 'No se pudo procesar', REJECTED: 'Rechazado', REINDEX_REQUIRED: 'Actualizar índice' };


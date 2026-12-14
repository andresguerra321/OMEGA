import assert from 'node:assert/strict';
import test from 'node:test';
import { readFileSync } from 'node:fs';

test('LegalExpedienteSecurityTab cumple Anti-Slop (cero emojis, lenguaje honesto) y se integra en ExpedientesPanel', () => {
  const tabSrc = readFileSync(new URL('./LegalExpedienteSecurityTab.jsx', import.meta.url), 'utf8');
  const panelSrc = readFileSync(new URL('./ExpedientesPanel.jsx', import.meta.url), 'utf8');
  const apiSrc = readFileSync(new URL('../lib/legalApi.js', import.meta.url), 'utf8');

  assert.ok(apiSrc.includes('/legal/expedientes/') && apiSrc.includes('/security-summary'));
  assert.ok(panelSrc.includes("['security', 'Seguridad']"));
  assert.ok(panelSrc.includes('LegalExpedienteSecurityTab'));
  assert.ok(tabSrc.includes('Seguridad del Expediente'));
  assert.ok(tabSrc.includes('sin señales detectadas con las reglas actuales'));
  assert.equal(/valor probatorio garantizado|expediente seguro/i.test(tabSrc), false);
  // Cero emojis en UI
  assert.equal(/[\u{1F300}-\u{1FAFF}]/u.test(tabSrc), false);
});

test('LegalDeskSecurityPanel (Q12) se conecta en App y SpatialNavPill sin emojis ni promesas falsas', () => {
  const deskSrc = readFileSync(new URL('./LegalDeskSecurityPanel.jsx', import.meta.url), 'utf8');
  const navSrc = readFileSync(new URL('./SpatialNavPill.jsx', import.meta.url), 'utf8');
  const appSrc = readFileSync(new URL('../App.jsx', import.meta.url), 'utf8');
  const apiSrc = readFileSync(new URL('../lib/legalApi.js', import.meta.url), 'utf8');

  assert.ok(apiSrc.includes('/legal/desk-security/inspect-file'));
  assert.ok(navSrc.includes("id: 'seguridad_despacho'"));
  assert.ok(appSrc.includes('LegalDeskSecurityPanel'));
  assert.ok(deskSrc.includes('Seguridad del Despacho'));
  assert.equal(/[\u{1F300}-\u{1FAFF}]/u.test(deskSrc), false);
});

test('LegalFactMatrixTab (F3/L5) se conecta en ExpedientesPanel sin emojis ni promesas de valor probatorio', () => {
  const matrixSrc = readFileSync(new URL('./LegalFactMatrixTab.jsx', import.meta.url), 'utf8');
  const panelSrc = readFileSync(new URL('./ExpedientesPanel.jsx', import.meta.url), 'utf8');
  assert.ok(panelSrc.includes("['matrix', 'Hechos y pruebas']"));
  assert.ok(matrixSrc.includes('Matriz Hechos y Pruebas'));
  assert.ok(matrixSrc.includes('no sustituyen valoración probatoria'));
  assert.equal(/[\u{1F300}-\u{1FAFF}]/u.test(matrixSrc), false);
});

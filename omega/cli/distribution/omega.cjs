#!/usr/bin/env node
const { spawnSync } = require('node:child_process');
const { join } = require('node:path');

const cli = join(__dirname, 'omega', 'cli', 'omega_cli.py');
const requirements = join(__dirname, 'omega', 'cli', 'requirements.lock');
const [command, ...args] = process.argv.slice(2);
const configuredPython = process.env.OMEGA_PYTHON;
const candidates = configuredPython
  ? [[configuredPython]]
  : process.platform === 'win32' ? [['py', '-3.12'], ['python']] : [['python3.12'], ['python3']];

for (const [python, ...interpreterArgs] of candidates) {
  if (command === 'setup' && args.length) {
    process.stderr.write('Uso: omega setup\n');
    process.exit(2);
  }
  const pythonArgs = command === 'setup'
    ? ['-m', 'pip', 'install', '--requirement', requirements]
    : [cli, ...process.argv.slice(2)];
  const result = spawnSync(python, [...interpreterArgs, ...pythonArgs], { stdio: 'inherit' });
  if (result.error?.code === 'ENOENT') continue;
  if (result.error) {
    process.stderr.write('OMEGA no pudo iniciar Python. Verifica OMEGA_PYTHON.\n');
    process.exit(2);
  }
  if (result.signal) {
    process.kill(process.pid, result.signal);
  }
  process.exit(result.status ?? 2);
}

process.stderr.write('OMEGA requiere Python 3.12. Configura la ruta del intérprete con OMEGA_PYTHON.\n');
process.exit(2);

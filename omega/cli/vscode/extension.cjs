const { execFile } = require('node:child_process');
const { dirname, isAbsolute, relative, resolve, sep } = require('node:path');
const { promisify } = require('node:util');
const vscode = require('vscode');

const execute = promisify(execFile);

function activate(context) {
  const diagnostics = vscode.languages.createDiagnosticCollection('OMEGA');
  const channel = vscode.window.createOutputChannel('OMEGA');
  context.subscriptions.push(diagnostics, channel, vscode.commands.registerCommand('omega.scanWorkspace', async () => {
    if (!vscode.workspace.isTrusted) {
      vscode.window.showWarningMessage('OMEGA requiere un espacio de trabajo de confianza.');
      return;
    }
    const folders = vscode.workspace.workspaceFolders || [];
    const folder = folders.length === 1 ? folders[0] : await vscode.window.showWorkspaceFolderPick();
    if (!folder || folder.uri.scheme !== 'file') return;

    const settings = vscode.workspace.getConfiguration('omega');
    const python = settings.get('pythonPath');
    const cli = settings.get('cliPath');
    if (!isAbsolute(python || '') || !isAbsolute(cli || '')) {
      vscode.window.showErrorMessage('Configura las rutas absolutas de Python y OMEGA CLI en los ajustes de usuario.');
      return;
    }
    const root = folder.uri.fsPath;
    try {
      await vscode.window.withProgress({
        location: vscode.ProgressLocation.Notification, title: 'OMEGA está revisando el repositorio', cancellable: true,
      }, async (_progress, cancellation) => {
        const abort = new AbortController();
        const onCancel = cancellation.onCancellationRequested(() => abort.abort());
        if (cancellation.isCancellationRequested) abort.abort();
        try {
          const { stdout } = await execute(python, [cli, 'scan', root, '--offline', '--format', 'sarif'], {
            cwd: dirname(cli), timeout: 90000, maxBuffer: 8 * 1024 * 1024,
            signal: abort.signal,
          });
          const run = JSON.parse(stdout).runs?.[0];
          if (!run) throw new Error('SARIF incompleto');
          const grouped = new Map();
          for (const finding of run.results || []) {
            const location = finding.locations?.[0]?.physicalLocation;
            const name = location?.artifactLocation?.uri;
            if (!name || isAbsolute(name) || /^[a-z][a-z0-9+.-]*:/i.test(name)) continue;
            const path = resolve(root, name);
            const local = relative(root, path);
            if (!local || local === '..' || local.startsWith('..' + sep) || isAbsolute(local)) continue;
            const line = Math.max(0, Math.min(100000, (location.region?.startLine || 1) - 1));
            const severity = finding.level === 'error'
              ? vscode.DiagnosticSeverity.Error : vscode.DiagnosticSeverity.Warning;
            const issue = new vscode.Diagnostic(new vscode.Range(line, 0, line, 1), String(finding.message?.text || ''), severity);
            issue.source = 'OMEGA';
            issue.code = finding.ruleId;
            const items = grouped.get(path) || [];
            items.push(issue);
            grouped.set(path, items);
          }
          diagnostics.clear();
          diagnostics.set([...grouped].map(([path, issues]) => [vscode.Uri.file(path), issues]));
          channel.clear();
          channel.appendLine(run.properties?.summary || `${run.results?.length || 0} hallazgos`);
          for (const limit of run.properties?.limitations || []) channel.appendLine(limit);
          channel.show(true);
        } finally {
          onCancel.dispose();
        }
      });
    } catch (error) {
      if (error.name !== 'AbortError') {
        vscode.window.showErrorMessage('OMEGA no pudo completar la revisión. Comprueba la instalación del CLI.');
      }
    }
  }));
}

module.exports = { activate };

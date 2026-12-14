# OMEGA en VS Code

La extensión ejecuta `omega scan --offline` en la carpeta seleccionada y muestra los hallazgos en **Problemas** y el resumen en **Salida → OMEGA**. La revisión se inicia desde la paleta con **OMEGA: Revisar repositorio**.

Configura `omega.pythonPath` y `omega.cliPath` en los ajustes de usuario. El primero apunta a un entorno Python 3.12 con las dependencias fijadas del CLI. El segundo apunta a `omega/cli/omega_cli.py` del checkout o del paquete preparado. Durante el desarrollo, abre esta carpeta como proyecto de extensión en VS Code y ejecuta el host de extensiones.

Desde esta carpeta puedes preparar un paquete local sin publicar.

```sh
npx --package @vscode/vsce@4.1.1 vsce package --no-dependencies --skip-license
```

En VS Code abre **Extensiones → Instalar desde VSIX** y selecciona el archivo generado.

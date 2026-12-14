# OMEGA CLI

Requiere Node.js 22 y Python 3.12. Crea un entorno virtual de Python y apunta `OMEGA_PYTHON` al intérprete de ese entorno. Ejecuta `setup` una vez para instalar las dependencias fijadas en el paquete.

```sh
npx --package @omega-security/cli omega setup
npx --package @omega-security/cli omega scan . --offline --fail-on HIGH
npx --package @omega-security/cli omega check npm:lodash@4.17.21 --json
```

Para escanear con el backend, configura `OMEGA_URL` con su URL HTTPS y `OMEGA_API_TOKEN` con un token de alcance `REPO_SCAN`. Usa `--format sarif` para generar resultados compatibles con GitHub Code Scanning.

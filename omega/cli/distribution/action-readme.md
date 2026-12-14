# OMEGA Repo Scanner

La Action analiza el código estáticamente y produce SARIF. Configura el token `REPO_SCAN` como secreto del repositorio. Para un análisis local en el runner, usa `offline: 'true'`.

```yaml
permissions:
  contents: read
  security-events: write

steps:
  - uses: actions/checkout@3d3c42e5aac5ba805825da76410c181273ba90b1
    with:
      persist-credentials: false
  - uses: andresguerra321/omega-scan-action@SHA_COMPLETO_DE_LA_PUBLICACION
    with:
      omega-url: ${{ vars.OMEGA_URL }}
      api-token: ${{ secrets.OMEGA_API_TOKEN }}
      fail-on: HIGH
```

Sustituye `SHA_COMPLETO_DE_LA_PUBLICACION` por el commit de la versión publicada. GitHub usa el permiso `security-events: write` para recibir SARIF. Configura `upload-sarif: 'false'` en los jobs que solo necesitan el resultado local.

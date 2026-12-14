# Banco de evaluación de Developer

El ejecutor mide el escaneo offline sobre snapshots de repositorios etiquetados. Registra verdaderos y falsos positivos, verdaderos y falsos negativos, precisión, exhaustividad, tasa de falsos positivos y duración.

```sh
python omega/cli/benchmark.py ruta/al/corpus.json --threshold HIGH
```

El catálogo contiene registros con `id`, `archive` relativo al catálogo y `expected_signal` booleano. Usa un ID opaco por caso y archivos comprimidos con el snapshot exacto evaluado. Guarda por separado la versión del escáner, las huellas de los archivos y la justificación de cada etiqueta.

Para publicar resultados, separa casos de incidentes de cadena de suministro con documentación pública y proyectos limpios con referencia fijada. Revisa la licencia antes de redistribuir snapshots, excluye datos sensibles y conserva solo fixtures mínimos cuando el código original no se pueda redistribuir. Fija las etiquetas antes de calibrar el umbral y conserva un conjunto separado para la evaluación final. El [catálogo OSV](https://google.github.io/osv.dev/data/) puede servir de índice de incidentes para la selección. Al medir cobertura online, reporta por separado las coincidencias con avisos usados también como fuente de etiquetas.

El corpus sintético del repositorio sirve para regresión. Los resultados del corpus de incidentes y repositorios reales quedan pendientes de curación y medición.

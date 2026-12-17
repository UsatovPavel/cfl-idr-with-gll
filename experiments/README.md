# Process INT sources in batches

This experiment uses the CFL-IDR code from `3baab233587533b8d45d4160730281870184d2fb`.
Compare the change against `feature/gll-graph-preprocessing`. The production CLI and its Gradle build are unchanged.

The experimental source set requires the research build of UCFS at `065ee20c9da3`.
Use JDK 21 and point `ucfsRepo` at a Maven repository containing
`org.ucfs:solver:0.1.0-batching-065ee20c9da3`. The bundled solver JAR lacks the required API.

```sh
./gradlew -p experiments -PucfsRepo=/path/to/local/maven/repository test
```

These tests check the implementation. A decision about merging requires a separate
comparison of answers, end-to-end JVM wall time and peak RSS against the development baseline.

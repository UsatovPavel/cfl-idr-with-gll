# Apply FLARE to the call projection of relational INT

This experiment uses the CFL-IDR code from `2d826fbd1da88a0c6feb12c5fbbbbfd940e67d8c`.
Compare the change against `feature/gll-graph-preprocessing`. The production CLI and its Gradle build are unchanged.

The experimental source set requires the research build of UCFS at `77b5695c95a4`.
Use JDK 21 and point `ucfsRepo` at a Maven repository containing
`org.ucfs:solver:0.1.0-flare-nobatch-77b5695c95a4`. The bundled solver JAR lacks the required API.

```sh
./gradlew -p experiments -PucfsRepo=/path/to/local/maven/repository test
```

These tests check the implementation. A decision about merging requires a separate
comparison of answers, end-to-end JVM wall time and peak RSS against the development baseline.

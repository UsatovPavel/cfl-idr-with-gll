# Explore GLL fact storage and grouped returns

This experiment uses the CFL-IDR code from `c8a825ef3e75c08fb3eca363e0279f0af5d0d05e`.
Compare the change against `dev`. The production CLI and its Gradle build are unchanged.

The experimental source set requires the research build of UCFS at `8bec606c52da`.
Use JDK 21 and point `ucfsRepo` at a Maven repository containing
`org.ucfs:solver:0.1.0-dev-8bec606c52da`. The bundled solver JAR lacks the required API.

```sh
./gradlew -p experiments -PucfsRepo=/path/to/local/maven/repository test
```

These tests check the implementation. A decision about merging requires a separate
comparison of answers, end-to-end JVM wall time and peak RSS against the development baseline.

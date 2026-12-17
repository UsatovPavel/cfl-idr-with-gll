plugins {
    kotlin("jvm") version "2.4.0"
}

repositories {
    maven { url = uri(providers.gradleProperty("ucfsRepo").get()) }
    mavenCentral()
}

dependencies {
    implementation("org.ucfs:solver:0.1.0-dev-8bec606c52da")
    testImplementation(kotlin("test"))
}

kotlin {
    jvmToolchain(21)
    sourceSets.main {
        // Reuse the fork's grammars and domain objects without compiling its CLI against a different UCFS API.
        kotlin.srcDir("../src/main/kotlin")
        kotlin.include("org/cfl_idr_with_gll/grammar/AlphaGrammars.kt",
            "org/cfl_idr_with_gll/grammar/BetaGrammars.kt",
            "org/cfl_idr_with_gll/grammar/GrammarUtils.kt",
            "org/cfl_idr_with_gll/models/**", "org/cfl_idr_with_gll/terminal/**",
            "org/cfl_idr_with_gll/StorageWitnesses.kt",
            "org/cfl_idr_with_gll/CompactRsmParser.kt",
            "org/cfl_idr_with_gll/FactCompletionLinks.kt",
            "org/cfl_idr_with_gll/FactIdIndex.kt",
            "org/cfl_idr_with_gll/ParserKeyRows.kt")
    }
}

tasks.test {
    useJUnitPlatform()
    maxHeapSize = "1g"
}

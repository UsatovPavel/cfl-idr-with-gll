plugins {
    kotlin("jvm") version "2.4.0"
}

repositories {
    maven { url = uri(providers.gradleProperty("ucfsRepo").get()) }
    mavenCentral()
}

dependencies {
    implementation("org.ucfs:solver:0.1.0-flare-nobatch-77b5695c95a4")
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
            "org/cfl_idr_with_gll/FlareIntersectionApproximation.kt",
            "org/cfl_idr_with_gll/IntersectionApproximation.kt",
            "org/cfl_idr_with_gll/RelationalIntersectionApproximation.kt",
            "org/cfl_idr_with_gll/grammar/regular/AdjacentDyckAutomaton.kt")
    }
}

tasks.test {
    useJUnitPlatform()
    maxHeapSize = "1g"
}

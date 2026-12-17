plugins {
	id("org.gradle.toolchains.foojay-resolver-convention") version "0.8.0"
}
rootProject.name = "cfl-idr-with-gll"
includeBuild("ucfs") {
	dependencySubstitution {
		substitute(module("org.ucfs:solver")).using(project(":solver"))
	}
}

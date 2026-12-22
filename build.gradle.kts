subprojects {
    apply(plugin = "java-library")
    apply(plugin = "maven-publish")

    group = "dev.nativebridge"
    version = "0.3.0"

    // Old enough for every JVM that runs Gradle or the game.
    configure<JavaPluginExtension> {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }

    repositories {
        mavenCentral()
    }

    dependencies {
        "testImplementation"("junit:junit:4.13.2")
    }

    tasks.withType<JavaCompile>().configureEach {
        options.encoding = "UTF-8"
        options.compilerArgs.addAll(listOf("--release", "11", "-Xlint:all,-processing,-options"))
    }

    tasks.withType<Jar>().configureEach {
        manifest.attributes("Implementation-Version" to project.version)
        isPreserveFileTimestamps = false
        isReproducibleFileOrder = true
    }

    tasks.withType<Test>().configureEach {
        testLogging.exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
}

// End-to-end test of the plugin: a miniature "game" with Minecraft's class names, an external library, a mod
// whose native library is written against the generated API, and a launcher with separate class loaders.
// Run with: ./gradlew -p integration-test check
subprojects {
    apply(plugin = "java")

    repositories {
        mavenCentral()
    }

    tasks.withType<JavaCompile>().configureEach {
        options.encoding = "UTF-8"
    }
}

// Shipped with every mod, so it has no dependencies.
tasks.named<Jar>("jar") {
    manifest.attributes(
        "Automatic-Module-Name" to "dev.nativebridge",
        // Lets NeoForge load it as a plain library, from Jar-in-Jar as well as in development runs.
        "FMLModType" to "LIBRARY"
    )
}

configure<PublishingExtension> {
    publications.create<MavenPublication>("maven") { from(components["java"]) }
}

dependencies {
    implementation("org.ow2.asm:asm:9.7.1")
}

// The C++ runtime travels inside the generator and is copied next to the generated headers.
tasks.named<ProcessResources>("processResources") {
    from("../runtime/include")
}

configure<PublishingExtension> {
    publications.create<MavenPublication>("maven") { from(components["java"]) }
}

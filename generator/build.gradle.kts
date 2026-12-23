dependencies {
    implementation("org.ow2.asm:asm:9.7.1")
}

// The runtimes travel inside the generator and are copied next to the generated code.
tasks.named<ProcessResources>("processResources") {
    from("../runtime/include")
    from("../rust") {
        include("*/Cargo.toml", "*/build.rs", "*/src/**/*.rs")
        exclude("*/src/generated")
        into("nativebridge/rust")
    }
}

configure<PublishingExtension> {
    publications.create<MavenPublication>("maven") { from(components["java"]) }
}

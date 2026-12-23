plugins {
    `java-gradle-plugin`
}

dependencies {
    implementation(project(":generator"))
    implementation(project(":bootstrap"))
}

gradlePlugin {
    plugins.create("nativeBridge") {
        id = "dev.nativebridge"
        implementationClass = "dev.nativebridge.gradle.NativeBridgePlugin"
        displayName = "NativeBridge"
        description = "Generates typed C++ and Rust APIs for the Java classes on the compile classpath"
    }
}

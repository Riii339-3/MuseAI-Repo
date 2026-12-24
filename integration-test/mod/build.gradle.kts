plugins {
    id("dev.nativebridge")
}

dependencies {
    implementation(project(":game"))
    implementation(project(":library"))
    // Compiled against readable names, running with others: what mappings are for.
    compileOnly(project(":mapped"))
    runtimeOnly(project(":obfuscated"))
    // Not there at run time.
    compileOnly(project(":optional"))
}

nativeBridge {
    id.set("examplemod")
    mappingFile.set(file("mappings.tsrg"))
    exclude {
        classes("com.example.library.Box.Hidden")
        members {
            methods("com.example.library.Box#excludedMethod")
        }
    }
    jenny {
        enabled.set(providers.gradleProperty("jenny").map { it.toBoolean() }.orElse(false))
    }
    cmake {
        enabled.set(true)
    }
    rust {
        enabled.set(true)
        fieldName("com.example.library.Fields#renamed", "raw_renamed")
        nonNullFields("com.example.library.Fields#config*")
    }
}

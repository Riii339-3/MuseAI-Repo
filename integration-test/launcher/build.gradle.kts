val mod by configurations.creating

dependencies {
    implementation("dev.nativebridge:bootstrap:0.5.0")
    mod(project(":mod"))
}

val run by tasks.registering(JavaExec::class) {
    classpath = project.the<SourceSetContainer>()["main"].runtimeClasspath
    mainClass.set("launcher.Launcher")
    val files: FileCollection = mod
    inputs.files(files)
    doFirst { args(files.asPath) }
    jvmArgs("-Xcheck:jni", "-Dnativebridge.verify=true")
}

tasks.named("check") { dependsOn(run) }

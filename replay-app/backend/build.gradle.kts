// The Replay App demo: an HTTP server that starts replays and shows their state. See replay-app/README.md.
// Configuration only (constraint C1): the logic is in the Scala sources.
plugins {
    application
}

// What every replay child JVM gets on its classpath, next to the jars of the picked image:
// the framework, what the framework needs at run time, and the adapter lister.
val replayRuntime: Configuration by configurations.creating {
    isCanBeConsumed = false
}

dependencies {
    implementation(libs.scala.library)
    implementation(libs.tapir.netty.server)
    implementation(libs.tapir.json.circe)
    implementation(libs.tapir.files)
    implementation(libs.tapir.swagger.ui.bundle)
    implementation(libs.circe.generic)
    implementation(libs.typesafe.config)
    implementation(libs.flyway.core)
    implementation(libs.hikari)
    implementation(libs.slf4j.api)
    runtimeOnly(libs.h2)
    runtimeOnly(libs.slf4j.simple)

    replayRuntime(project(":replay-framework"))
    replayRuntime(project(":replay-app-adapter-lister"))

    testImplementation(libs.scalatest)
    testRuntimeOnly(libs.scalatest.junit.runner)
    testRuntimeOnly(libs.junit.platform.engine)
    testRuntimeOnly(libs.junit.platform.launcher)
}

application {
    mainClass.set("replay.app.Main")
}

val replayRuntimeLib = tasks.register<Sync>("replayRuntimeLib") {
    group = "replay app"
    description = "Copies the jars that every replay child JVM needs into one folder."
    from(replayRuntime)
    into(layout.buildDirectory.dir("replay-runtime/lib"))
}

// The demo image: a folder that stands in for one image of the registry. It holds the fixture task handler of the
// framework's tests, its adapter, and the made-up recorded runs of the stand-in warehouse.
evaluationDependsOn(":replay-framework")
val frameworkProject = project(":replay-framework")
val frameworkTest = frameworkProject.the<SourceSetContainer>()["test"]

val demoHandlersJar = tasks.register<Jar>("demoHandlersJar") {
    archiveFileName.set("demo-task-handlers.jar")
    destinationDirectory.set(layout.buildDirectory.dir("demo-image-jar"))
    from(frameworkTest.output) {
        include("replay/fixture/**", "META-INF/services/**")
    }
}

val demoImage = tasks.register<Sync>("demoImage") {
    group = "replay app"
    description = "Builds the demo image folder that stands in for an image in the registry."
    into(layout.buildDirectory.dir("demo-images/demo-1"))
    from("demo-image")
    from(demoHandlersJar) {
        into("lib")
    }
    from(frameworkProject.file("src/test/scala/replay/fixture")) {
        into("sources/replay/fixture")
    }
}

// The pages are built with npm. Only `run` needs them: `build` and `test` work without Node.
val frontendDirectory = layout.projectDirectory.dir("../frontend")
val npm = if (org.gradle.internal.os.OperatingSystem.current().isWindows) "npm.cmd" else "npm"

val frontendInstall = tasks.register<Exec>("frontendInstall") {
    group = "replay app"
    description = "Installs the packages of the pages."
    workingDir = frontendDirectory.asFile
    commandLine(npm, "ci")
    inputs.files(frontendDirectory.file("package.json"), frontendDirectory.file("package-lock.json"))
    outputs.file(frontendDirectory.file("node_modules/.package-lock.json"))
}

val frontendBuild = tasks.register<Exec>("frontendBuild") {
    group = "replay app"
    description = "Builds the pages into replay-app/frontend/dist."
    dependsOn(frontendInstall)
    workingDir = frontendDirectory.asFile
    commandLine(npm, "run", "build")
    inputs.dir(frontendDirectory.dir("src"))
    inputs.dir(frontendDirectory.dir("public"))
    inputs.files(
        fileTree(frontendDirectory) {
            include("*.json", "*.ts", "*.js", "*.html")
        }
    )
    outputs.dir(frontendDirectory.dir("dist"))
}

// The specs of the pages run with Node. They are not a part of `build`, so that a build needs no Node.
tasks.register<Exec>("frontendTest") {
    group = "replay app"
    description = "Runs the specs of the pages."
    dependsOn(frontendInstall)
    workingDir = frontendDirectory.asFile
    commandLine(npm, "test")
}

// Every -PreplayApp.<name>=<value> becomes the setting replayApp.<name> of the App.
val appSettings = providers.gradlePropertiesPrefixedBy("replayApp.")

tasks.named<JavaExec>("run") {
    group = "replay app"
    description = "Starts the Replay App demo with the demo image. Open http://localhost:8080"
    dependsOn(replayRuntimeLib, demoImage, frontendBuild)
    jvmArgs("-Xmx512m", "-XX:-HeapDumpOnOutOfMemoryError")
    systemProperty("replayApp.runtimeLib", layout.buildDirectory.dir("replay-runtime/lib").get().asFile.absolutePath)
    systemProperty("replayApp.imagesRoot", layout.buildDirectory.dir("demo-images").get().asFile.absolutePath)
    systemProperty("replayApp.staticDir", frontendDirectory.dir("dist").asFile.absolutePath)
    doFirst {
        appSettings.get().forEach { (name, value) -> systemProperty(name, value) }
    }
}

tasks.named<Test>("test") {
    // The end-to-end spec starts real replays, so it needs the framework jars and the demo image.
    dependsOn(replayRuntimeLib, demoImage)
    systemProperty("replayApp.runtimeLib", layout.buildDirectory.dir("replay-runtime/lib").get().asFile.absolutePath)
    systemProperty("replayApp.imagesRoot", layout.buildDirectory.dir("demo-images").get().asFile.absolutePath)
}

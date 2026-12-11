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

// The small program that starts npm for the pages. It is not a part of the App.
val npmStarter: Configuration by configurations.creating {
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

    npmStarter(project(":replay-app-npm-starter"))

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

// The demo images: three folders that stand in for the images of the registry. Everything in them is made up.
//
//     task-service-demo-1      the fixture task handler of the framework's tests, with its adapter
//     task-service-demo-2      a second build of the same task handler
//     notify-service-demo-1    a service without a task handler: its jar holds no adapter
//
// demo-images/<folder>/image.json names each image and says when it was pushed.
evaluationDependsOn(":replay-framework")
val frameworkProject = project(":replay-framework")
val frameworkTest = frameworkProject.the<SourceSetContainer>()["test"]
val demoImageJars = layout.buildDirectory.dir("demo-image-jars")

val demoHandlersJar = tasks.register<Jar>("demoHandlersJar") {
    archiveFileName.set("demo-task-handlers.jar")
    destinationDirectory.set(demoImageJars.map { it.dir("task-service-demo-1") })
    from(frameworkTest.output) {
        include("replay/fixture/**", "META-INF/services/**")
    }
}

// The same classes again. The manifest names the build, so this jar gets a digest of its own, as a second build would.
val demoHandlersSecondBuildJar = tasks.register<Jar>("demoHandlersSecondBuildJar") {
    archiveFileName.set("demo-task-handlers.jar")
    destinationDirectory.set(demoImageJars.map { it.dir("task-service-demo-2") })
    manifest {
        attributes("Implementation-Version" to "demo-2")
    }
    from(frameworkTest.output) {
        include("replay/fixture/**", "META-INF/services/**")
    }
}

// A jar with a manifest and nothing else. No adapter is in it, so its image has no task handler.
val demoNoHandlerJar = tasks.register<Jar>("demoNoHandlerJar") {
    archiveFileName.set("notify-service.jar")
    destinationDirectory.set(demoImageJars.map { it.dir("notify-service-demo-1") })
    manifest {
        attributes("Implementation-Title" to "notify-service")
    }
}

val demoImages = tasks.register<Sync>("demoImages") {
    group = "replay app"
    description = "Builds the demo image folders that stand in for the images of the registry."
    into(layout.buildDirectory.dir("demo-images"))
    from("demo-images")
    from(demoHandlersJar) {
        into("task-service-demo-1/lib")
    }
    from(demoHandlersSecondBuildJar) {
        into("task-service-demo-2/lib")
    }
    from(demoNoHandlerJar) {
        into("notify-service-demo-1/lib")
    }
    // The report shows the source lines that a replay reached, so the two images with a task handler hold its sources.
    listOf("task-service-demo-1", "task-service-demo-2").forEach { image ->
        from(frameworkProject.file("src/test/scala/replay/fixture")) {
            into("$image/sources/replay/fixture")
        }
    }
}

// The pages are built with npm. Only `run` needs them: `build` and `test` work without Node.
//
// A task does not start npm itself. It starts replay.app.npm.NpmMain in a JVM of its own, and that program starts
// npm. So npm is found on the PATH of the terminal, also when the Gradle daemon was started before Node was
// installed. When Node is missing or too old, the program says so in plain words.
val frontendDirectory = layout.projectDirectory.dir("../frontend")

// What every npm task shares: it starts `npm <arguments>` in the folder of the pages.
fun JavaExec.npm(vararg arguments: String) {
    classpath = npmStarter
    mainClass.set("replay.app.npm.NpmMain")
    workingDir = frontendDirectory.asFile
    jvmArgs("-Xmx64m", "-XX:-HeapDumpOnOutOfMemoryError")
    args(*arguments)
}

val frontendInstall = tasks.register<JavaExec>("frontendInstall") {
    group = "replay app"
    description = "Installs the packages of the pages."
    npm("ci")
    inputs.files(frontendDirectory.file("package.json"), frontendDirectory.file("package-lock.json"))
    outputs.file(frontendDirectory.file("node_modules/.package-lock.json"))
}

val frontendBuild = tasks.register<JavaExec>("frontendBuild") {
    group = "replay app"
    description = "Builds the pages into replay-app/frontend/dist."
    dependsOn(frontendInstall)
    npm("run", "build")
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
tasks.register<JavaExec>("frontendTest") {
    group = "replay app"
    description = "Runs the specs of the pages."
    dependsOn(frontendInstall)
    npm("test")
}

// Every -PreplayApp.<name>=<value> becomes the setting replayApp.<name> of the App.
val appSettings = providers.gradlePropertiesPrefixedBy("replayApp.")

tasks.named<JavaExec>("run") {
    group = "replay app"
    description = "Starts the Replay App demo with the demo images. Open http://localhost:8080"
    dependsOn(replayRuntimeLib, demoImages, frontendBuild)
    jvmArgs("-Xmx512m", "-XX:-HeapDumpOnOutOfMemoryError")
    systemProperty("replayApp.runtimeLib", layout.buildDirectory.dir("replay-runtime/lib").get().asFile.absolutePath)
    systemProperty("replayApp.imagesRoot", layout.buildDirectory.dir("demo-images").get().asFile.absolutePath)
    systemProperty("replayApp.staticDir", frontendDirectory.dir("dist").asFile.absolutePath)
    doFirst {
        appSettings.get().forEach { (name, value) -> systemProperty(name, value) }
    }
}

tasks.named<Test>("test") {
    // The end-to-end spec starts real replays, so it needs the framework jars and the demo images.
    dependsOn(replayRuntimeLib, demoImages)
    systemProperty("replayApp.runtimeLib", layout.buildDirectory.dir("replay-runtime/lib").get().asFile.absolutePath)
    systemProperty("replayApp.imagesRoot", layout.buildDirectory.dir("demo-images").get().asFile.absolutePath)
}

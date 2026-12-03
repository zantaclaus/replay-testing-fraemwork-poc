// The replay commands of one agent module. An agent module gets them with one line in its build file:
//
//     apply(from = rootProject.file("gradle/replay-tasks.gradle.kts"))
//
// Configuration only (constraint C1): each task starts a Scala main class of the framework on the module's test
// classpath, and passes every -Preplay.<name>=<value> on as --<name>=<value>.
val replayZone = providers.gradleProperty("replayZone").orElse("UTC")
val replayOptions = providers.gradlePropertiesPrefixedBy("replay.")
val testClasspath = the<SourceSetContainer>()["test"].runtimeClasspath
// Where and how Gradle was started. replayWatch draws in place, which arrives only in quiet mode with the plain
// console, and a session prints the command that starts replayWatch for its module.
val gradleStart = listOf(
    "--gradleProject=${project.path}",
    "--gradleConsole=${gradle.startParameter.consoleOutput}",
    "--gradleLogLevel=${gradle.startParameter.logLevel}"
)

mapOf(
    "replay" to ("replay.cli.ReplayMain" to "Pre-checks, sync what is missing, replay every recorded run, report."),
    "replayRun" to ("replay.cli.ReplayRunMain" to "Reproduce a few recorded runs by id. Add --debug-jvm to attach a debugger."),
    "replayCompare" to ("replay.cli.ReplayCompareMain" to "Compare the results of two sessions: fixed, broken, moved."),
    "replaySync" to ("replay.cli.ReplaySyncMain" to "Only fill the local store for a window. Nothing is replayed."),
    "replayReport" to ("replay.cli.ReplayReportMain" to "Write the reports of a session again, without replaying."),
    "replayProbe" to ("replay.cli.ReplayProbeMain" to "Measure how the fetch time depends on the batch size."),
    "replayClean" to ("replay.cli.ReplayCleanMain" to "Delete old data, or sessions and packs on request."),
    "replayWatch" to ("replay.cli.ReplayWatchMain" to "Show the session that runs on one screen. Needs -q --console=plain.")
).forEach { (taskName, mainAndAbout) ->
    tasks.register<JavaExec>(taskName) {
        group = "replay"
        description = mainAndAbout.second
        classpath = testClasspath
        mainClass.set(mainAndAbout.first)
        // N3: fixed heap. S4: no heap dumps. N5: the production time zone.
        jvmArgs("-Xmx1g", "-XX:-HeapDumpOnOutOfMemoryError", "-Duser.timezone=${replayZone.get()}")
        argumentProviders.add(CommandLineArgumentProvider {
            replayOptions.get().map { (name, value) -> "--${name.removePrefix("replay.")}=$value" } + gradleStart
        })
    }
}

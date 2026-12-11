rootProject.name = "replay-testing-framework"

dependencyResolutionManagement {
    repositories {
        mavenCentral()
    }
}

// engine-standin : stand-ins for the real engine types (delete when moving into the real repository)
// replay-framework: the replay framework (one module)
// An agent module is added here. The branch feature/sample-agent-adapter shows one.
include("engine-standin", "replay-framework")

// replay-app/adapter-lister: prints the adapters of an image, in a JVM of its own
// replay-app/npm-starter   : starts npm for the pages, in a JVM of its own
// replay-app/backend       : the Replay App demo (see replay-app/README.md). Its pages are in replay-app/frontend
include("replay-app-adapter-lister", "replay-app-npm-starter", "replay-app-backend")
project(":replay-app-adapter-lister").projectDir = file("replay-app/adapter-lister")
project(":replay-app-npm-starter").projectDir = file("replay-app/npm-starter")
project(":replay-app-backend").projectDir = file("replay-app/backend")

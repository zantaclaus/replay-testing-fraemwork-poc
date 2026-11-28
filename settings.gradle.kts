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

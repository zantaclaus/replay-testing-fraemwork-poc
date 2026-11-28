rootProject.name = "replay-testing-framework"

dependencyResolutionManagement {
    repositories {
        mavenCentral()
    }
}

// engine-standin : stand-ins for the real engine types (delete when moving into the real repository)
// replay-framework: the replay framework (one module)
// sample-agent   : a sample agent that proves the adapter contract end to end
include("engine-standin", "replay-framework", "sample-agent")

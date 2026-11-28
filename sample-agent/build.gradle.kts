// A sample agent. Production code (src/main) knows only the engine types.
// The replay adapter, the fakes and the synthetic legacy behaviour live in src/test.
dependencies {
    implementation(project(":engine-standin"))
    implementation(libs.scala.library)
    implementation(libs.cats.core)
    implementation(libs.circe.core)
    implementation(libs.circe.generic)
    implementation(libs.circe.parser)
    implementation(libs.guice)

    // The framework is on the test classpath only (constraint C2).
    testImplementation(project(":replay-framework"))
    testImplementation(libs.scalatest)
    testImplementation(libs.mockito.core)
    testRuntimeOnly(libs.scalatest.junit.runner)
    testRuntimeOnly(libs.junit.platform.engine)
    testRuntimeOnly(libs.junit.platform.launcher)
}

// The seven replay commands of this module: replay, replayRun, replayCompare, replaySync, replayReport, replayProbe, replayClean.
apply(from = rootProject.file("gradle/replay-tasks.gradle.kts"))

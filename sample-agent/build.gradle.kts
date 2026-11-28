// A sample agent. Production code (src/main) knows only the engine types.
dependencies {
    implementation(project(":engine-standin"))
    implementation(libs.scala.library)
    implementation(libs.cats.core)
    implementation(libs.circe.core)
    implementation(libs.circe.generic)
    implementation(libs.circe.parser)
    implementation(libs.guice)

    testImplementation(libs.scalatest)
    testImplementation(libs.mockito.core)
    testRuntimeOnly(libs.scalatest.junit.runner)
    testRuntimeOnly(libs.junit.platform.engine)
    testRuntimeOnly(libs.junit.platform.launcher)
}

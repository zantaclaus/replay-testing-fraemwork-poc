// Starts npm for the pages of the App, in a JVM of its own. See NpmMain.
dependencies {
    implementation(libs.scala.library)
    implementation(libs.circe.parser)

    testImplementation(libs.scalatest)
    testRuntimeOnly(libs.scalatest.junit.runner)
    testRuntimeOnly(libs.junit.platform.engine)
    testRuntimeOnly(libs.junit.platform.launcher)
}

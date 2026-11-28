// The replay framework. Agent modules use it on their test or test-fixture classpath only, never in production code.
dependencies {
    api(project(":engine-standin"))
    api(libs.scala.library)
    api(libs.cats.core)
    api(libs.circe.core)
    api(libs.circe.generic)
    api(libs.circe.parser)
    api(libs.guice)
    api(libs.typesafe.config)
    implementation(libs.jacoco.core)
    // The agent jar that replay workers start with (-javaagent). It only has to be on the classpath to be found.
    runtimeOnly("org.jacoco:org.jacoco.agent:${libs.versions.jacoco.get()}:runtime")
    // The MySQL-protocol driver for the real warehouse. Its X DevAPI part is not used.
    runtimeOnly(libs.mysql.connector) {
        exclude(group = "com.google.protobuf")
    }

    testImplementation(libs.scalatest)
    testImplementation(libs.circe.literal)
    testImplementation(libs.mockito.core)
    testRuntimeOnly(libs.scalatest.junit.runner)
    testRuntimeOnly(libs.junit.platform.engine)
    testRuntimeOnly(libs.junit.platform.launcher)
}

// Runs in a child JVM on the jars of one image. The framework is on that classpath already, so nothing is bundled.
dependencies {
    compileOnly(project(":replay-framework"))
}

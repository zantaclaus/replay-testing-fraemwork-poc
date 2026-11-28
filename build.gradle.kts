// Root build: shared configuration only. All logic lives in Scala sources (constraint C1).
plugins {
    id("com.diffplug.spotless") version "7.0.2" apply false
}

subprojects {
    apply(plugin = "scala")
    apply(plugin = "java-library")
    apply(plugin = "com.diffplug.spotless")

    group = "replay"
    version = "0.1.0"

    extensions.configure<JavaPluginExtension> {
        toolchain {
            languageVersion.set(JavaLanguageVersion.of(21))
        }
    }

    tasks.withType<ScalaCompile>().configureEach {
        scalaCompileOptions.additionalParameters = listOf(
            "-deprecation",
            "-feature",
            "-unchecked",
            "-Xlint:unused",
            "-Xfatal-warnings",
            "-release:21"
        )
    }

    tasks.withType<Test>().configureEach {
        useJUnitPlatform {
            includeEngines("scalatest")
        }
        maxHeapSize = "1g"
        // N5: replay code refuses to run outside the production time zone, and the sample's zone is UTC.
        jvmArgs("-Duser.timezone=UTC", "-XX:-HeapDumpOnOutOfMemoryError")
        testLogging {
            events("failed", "skipped")
            showStandardStreams = false
            exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
        }
    }

    extensions.configure<com.diffplug.gradle.spotless.SpotlessExtension> {
        scala {
            scalafmt("3.8.3").configFile(rootProject.file(".scalafmt.conf"))
        }
    }
}

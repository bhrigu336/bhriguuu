// Root build file for the Switchyard monorepo.
// Each service lives under services/<name> and configures itself; shared
// conventions stay here so new modules (switch, network-sim, issuer-sim, ...)
// inherit them as later phases land.

plugins {
    java
}

allprojects {
    group = "io.switchyard"
    version = "0.1.0-SNAPSHOT"

    repositories {
        mavenCentral()
    }
}

subprojects {
    apply(plugin = "java")

    extensions.configure<JavaPluginExtension> {
        toolchain {
            languageVersion.set(JavaLanguageVersion.of(21))
        }
    }

    tasks.withType<Test>().configureEach {
        useJUnitPlatform()
        testLogging {
            events("passed", "skipped", "failed")
            showStandardStreams = false
        }
    }
}

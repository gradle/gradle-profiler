plugins {
    id("profiler.embedded-library")
}

dependencies {
    api(gradleApi())

    testImplementation(libs.bundles.testDependencies)
}

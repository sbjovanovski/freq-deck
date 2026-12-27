// Top-level build file where you can add configuration options common to all sub-projects/modules.
plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.google.devtools.ksp) apply false
    alias(libs.plugins.jetbrains.kotlin.plugin.serialization) apply false
}

tasks.register<Exec>("createRelease") {
    group = "publishing"
    description = "Bumps version, runs tests, builds APK, tags v<releaseVersion>, and pushes to trigger GitHub Release."

    doFirst {
        val version = project.findProperty("releaseVersion")?.toString()?.trim()
            ?: throw GradleException("Missing -PreleaseVersion=<version> (e.g. ./gradlew createRelease -PreleaseVersion=1.1.0)")
        val notes = project.findProperty("releaseNotes")?.toString()
        val dryRun = project.findProperty("dryRun")?.toString()?.toBoolean() == true
        val skipPush = project.findProperty("skipPush")?.toString()?.toBoolean() == true
        val buildType = project.findProperty("buildType")?.toString()?.trim()

        val argsList = mutableListOf("bash", "${rootDir.absolutePath}/scripts/release.sh", version)
        if (!notes.isNullOrBlank()) argsList.add(notes)
        if (!buildType.isNullOrBlank()) argsList.add("--build-type=$buildType")
        if (dryRun) argsList.add("--dry-run")
        if (skipPush) argsList.add("--skip-push")

        commandLine(argsList)
    }
}

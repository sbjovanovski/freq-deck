import java.io.File
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.google.devtools.ksp)
    alias(libs.plugins.jetbrains.kotlin.plugin.serialization)
}

fun computeVersionCodeFromTag(tag: String): Int {
    val clean = tag.trim().removePrefix("v").removePrefix("V").substringBefore("-")
    val parts = clean.split(".")
    val major = parts.getOrNull(0)?.toIntOrNull() ?: 0
    val minor = parts.getOrNull(1)?.toIntOrNull() ?: 0
    val patch = parts.getOrNull(2)?.toIntOrNull() ?: 0
    return (major * 10000 + minor * 100 + patch).coerceAtLeast(1)
}

val gitTagFromRepo = providers.exec {
    workingDir = rootProject.projectDir
    commandLine("git", "describe", "--tags", "--abbrev=0")
    isIgnoreExitValue = true
}.standardOutput.asText.map { it.trim() }.orNull
    ?.takeIf { it.isNotBlank() && !it.contains("fatal", ignoreCase = true) }

val resolvedGitTag = providers.gradleProperty("appGitTag").orNull?.takeIf { it.isNotBlank() }
    ?: providers.environmentVariable("GITHUB_REF_NAME").orNull?.takeIf { it.startsWith("v", ignoreCase = true) }
    ?: gitTagFromRepo
    ?: "v0.0.1"

val derivedVersionName = resolvedGitTag.removePrefix("v").removePrefix("V").ifBlank { "0.0.1" }
val derivedVersionCode = computeVersionCodeFromTag(resolvedGitTag)

val keystoreProps = Properties().apply {
    val content = providers.fileContents(
        rootProject.layout.projectDirectory.file("keystore.properties")
    ).asText.orNull
    if (!content.isNullOrBlank()) {
        load(content.reader())
    }
}

val signingStoreFilePath = providers.environmentVariable("SIGNING_STORE_FILE").orNull?.takeIf { it.isNotBlank() }
    ?: keystoreProps.getProperty("storeFile")?.takeIf { it.isNotBlank() }
val signingStorePassword = providers.environmentVariable("SIGNING_STORE_PASSWORD").orNull?.takeIf { it.isNotBlank() }
    ?: keystoreProps.getProperty("storePassword")?.takeIf { it.isNotBlank() }
val signingKeyAlias = providers.environmentVariable("SIGNING_KEY_ALIAS").orNull?.takeIf { it.isNotBlank() }
    ?: keystoreProps.getProperty("keyAlias")?.takeIf { it.isNotBlank() }
val signingKeyPassword = providers.environmentVariable("SIGNING_KEY_PASSWORD").orNull?.takeIf { it.isNotBlank() }
    ?: keystoreProps.getProperty("keyPassword")?.takeIf { it.isNotBlank() }

val signingStoreFile = signingStoreFilePath?.let { path ->
    val file = File(path)
    if (file.isAbsolute) file else rootProject.file(path)
}?.takeIf { it.isFile }

val hasPersistentSigning = signingStoreFile != null &&
    !signingStorePassword.isNullOrBlank() &&
    !signingKeyAlias.isNullOrBlank() &&
    !signingKeyPassword.isNullOrBlank()

android {
    namespace = "com.example.freqdeck"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "com.example.freqdeck"
        minSdk = 29
        targetSdk = 37
        versionCode = derivedVersionCode
        versionName = derivedVersionName

        buildConfigField("String", "APP_GIT_TAG", "\"$resolvedGitTag\"")

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        if (hasPersistentSigning) {
            create("freqdeck") {
                storeFile = signingStoreFile
                storePassword = signingStorePassword
                keyAlias = signingKeyAlias
                keyPassword = signingKeyPassword
            }
        }
    }

    buildTypes {
        debug {
            if (hasPersistentSigning) {
                signingConfig = signingConfigs.getByName("freqdeck")
            }
        }
        release {
            if (hasPersistentSigning) {
                signingConfig = signingConfigs.getByName("freqdeck")
            }
            optimization {
                enable = true
                packageScope = setOf("androidx.**", "kotlin.**", "kotlinx.**")
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
}

base {
    archivesName.set("FreqDeck")
}

androidComponents {
    onVariants { variant ->
        val variantCap = variant.name.replaceFirstChar { it.uppercase() }
        val exportApkTask = tasks.register<Copy>("export${variantCap}FreqDeckApk") {
            from(variant.artifacts.get(com.android.build.api.artifact.SingleArtifact.APK)) {
                include("*.apk")
                rename { "FreqDeck.apk" }
            }
            into(layout.buildDirectory.dir("outputs/freqdeck/${variant.name}"))
        }
        afterEvaluate {
            tasks.matching { it.name == "assemble$variantCap" }.configureEach {
                finalizedBy(exportApkTask)
            }
        }
    }
}

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.accompanist.permissions)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.camera.camera2)
    implementation(libs.androidx.camera.core)
    implementation(libs.androidx.camera.lifecycle)
    implementation(libs.androidx.camera.view)
    implementation(libs.androidx.compose.adaptive)
    implementation(libs.androidx.compose.adaptive.layout)
    implementation(libs.androidx.compose.adaptive.navigation3)
    implementation(libs.androidx.compose.material.icons.core)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.viewmodel.navigation3)
    implementation(libs.androidx.navigation3.runtime)
    implementation(libs.androidx.navigation3.ui)
    implementation(libs.androidx.room.ktx)
    implementation(libs.androidx.room.runtime)
    implementation(libs.coil.compose)
    implementation(libs.converter.moshi)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.serialization.core)
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
    implementation("com.github.topjohnwu.libsu:core:5.2.2")
    implementation(libs.logging.interceptor)
    implementation(libs.moshi.kotlin)
    implementation(libs.okhttp)
    implementation(libs.play.services.location)
    implementation(libs.retrofit)
    testImplementation(libs.androidx.core)
    testImplementation(libs.androidx.junit)
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.runner)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    debugImplementation(libs.androidx.compose.ui.tooling)
    "ksp"(libs.androidx.room.compiler)
    "ksp"(libs.moshi.kotlin.codegen)
}
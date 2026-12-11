import java.io.IOException
import java.security.KeyStore
import java.time.LocalDate

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
    alias(libs.plugins.ktlint)
    alias(libs.plugins.detekt)
}

/** Today's date via a value source, so the configuration cache cannot serve a stale one. */
abstract class BuildDate : ValueSource<String, ValueSourceParameters.None> {
    override fun obtain(): String = LocalDate.now().toString()
}

val buildDate: LocalDate = LocalDate.parse(providers.of(BuildDate::class.java) {}.get())

// Signing comes from SIEVA_RELEASE_* Gradle properties or the git-ignored .env and keystore one directory up.
val containerRoot: File = rootProject.projectDir.parentFile

android {
    namespace = "dev.loklifay.sieva"
    compileSdk {
        version = release(37) { minorApiLevel = 1 }
    }

    val dotEnv = providers.fileContents(rootProject.layout.projectDirectory.file("../.env")).asText.orNull
        ?.removePrefix("﻿")
        ?.lines()
        ?.map { it.trim().removePrefix("export ") }
        ?.filter { '=' in it && !it.startsWith("#") }
        ?.associate { it.substringBefore('=').trim() to it.substringAfter('=').trim().removeSurrounding("\"") }
        .orEmpty()
    fun signingValue(name: String): String? =
        providers.gradleProperty("SIEVA_RELEASE_$name").orNull ?: dotEnv["SIEVA_RELEASE_$name"]

    fun discoverKeystore(): File {
        signingValue("STORE_FILE")?.let { return rootProject.file(it) }
        val byConvention = File(containerRoot, "sieva-release.p12")
        if (byConvention.exists()) return byConvention
        val loneP12 = containerRoot.listFiles { file -> file.isFile && file.extension == "p12" }?.singleOrNull()
        return loneP12 ?: byConvention
    }

    fun onlyKeyAlias(keystore: File, password: String): String? {
        if (!keystore.exists()) return null
        val keyStore = KeyStore.getInstance("PKCS12")
        try {
            keystore.inputStream().use { keyStore.load(it, password.toCharArray()) }
        } catch (e: IOException) {
            logger.warn("Cannot open $keystore to find its key alias: ${e.message}")
            return null
        }
        val aliases = keyStore.aliases().toList().filter(keyStore::isKeyEntry)
        if (aliases.size != 1) logger.warn("$keystore holds ${aliases.size} keys; set SIEVA_RELEASE_KEY_ALIAS")
        return aliases.singleOrNull()
    }

    val releaseKeystore = discoverKeystore()
    val releasePassword = signingValue("STORE_PASSWORD") ?: signingValue("KEY_PASSWORD")
    val signingKeys = listOf("STORE_FILE", "STORE_PASSWORD", "KEY_ALIAS", "KEY_PASSWORD")
    val releaseConfigured = releaseKeystore.exists() || signingKeys.any { signingValue(it) != null }
    if (releaseConfigured) {
        signingConfigs {
            create("release") {
                storeFile = releaseKeystore
                storePassword = releasePassword
                keyPassword = signingValue("KEY_PASSWORD") ?: releasePassword
                keyAlias = signingValue("KEY_ALIAS") ?: releasePassword?.let { onlyKeyAlias(releaseKeystore, it) }
            }
        }
    }

    defaultConfig {
        applicationId = "dev.loklifay.sieva"
        minSdk = 26
        targetSdk = 36
        versionCode = buildDate.year * 10_000 + buildDate.monthValue * 100 + buildDate.dayOfMonth
        versionName = "${buildDate.year}.${buildDate.monthValue}.${buildDate.dayOfMonth}"
    }

    buildTypes {
        release {
            optimization {
                enable = true
            }
            signingConfig = signingConfigs.findByName("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    androidResources {
        val translated = file("src/main/res").listFiles { dir -> dir.isDirectory }.orEmpty()
            .mapNotNull { Regex("values-([a-z]{2,3})").matchEntire(it.name)?.groupValues?.get(1) }
            .sorted()
        localeFilters += listOf("en") + translated
    }

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            isReturnDefaultValues = true
        }
    }
}

val releaseSigning = android.signingConfigs.findByName("release")
val releaseSigningProblems = if (releaseSigning == null) {
    listOf("signing config (no keystore found and no SIEVA_RELEASE_* set)")
} else {
    listOfNotNull(
        "keystore file".takeUnless { releaseSigning.storeFile?.exists() == true },
        "SIEVA_RELEASE_STORE_PASSWORD".takeIf { releaseSigning.storePassword.isNullOrEmpty() },
        "SIEVA_RELEASE_KEY_ALIAS (or a keystore with a single key)".takeIf { releaseSigning.keyAlias.isNullOrEmpty() },
        "SIEVA_RELEASE_KEY_PASSWORD".takeIf { releaseSigning.keyPassword.isNullOrEmpty() },
    )
}
gradle.taskGraph.whenReady {
    val packagesRelease = allTasks.any { it.name == "packageRelease" || it.name == "packageReleaseBundle" }
    if (packagesRelease && releaseSigningProblems.isNotEmpty()) {
        throw GradleException(
            "Release builds are not signed with the debug key, and the release signing config is " +
                "incomplete: missing ${releaseSigningProblems.joinToString()}. Create the keystore once with " +
                "`bun scripts/make-release-key.ts`, or drop sieva-release.p12 in the project container " +
                "and put SIEVA_RELEASE_STORE_PASSWORD in the container's .env. See docs/build.md.",
        )
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

ktlint {
    android.set(true)
    verbose.set(true)
    filter {
        exclude("*.kts")
    }
}

detekt {
    config.setFrom("$rootDir/config/detekt/detekt.yml")
    baseline = file("$projectDir/detekt-baseline.xml")
    buildUponDefaultConfig = true
    parallel = true
}

dependencies {
    detektPlugins(libs.detekt.compose.rules)

    implementation(project(":engine"))

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.graphics)
    implementation(libs.compose.material3)
    implementation(libs.compose.animation)
    implementation(libs.compose.foundation)
    implementation(libs.lucide.icons)
    debugImplementation(libs.compose.ui.tooling)
    implementation(libs.compose.ui.tooling.preview)

    implementation(libs.activity.compose)
    implementation(libs.navigation.compose)
    implementation(libs.core.ktx)
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.lifecycle.viewmodel.compose)
    implementation(libs.datastore.preferences)
    implementation(libs.splashscreen)
    implementation(libs.appcompat)
    implementation(libs.exifinterface)

    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    implementation(libs.hilt.lifecycle.viewmodel.compose)

    implementation(libs.coil.compose)

    implementation(libs.coroutines.android)

    implementation(libs.serialization.json)

    testImplementation(libs.junit5)
    testRuntimeOnly(libs.junit5.launcher)
    testImplementation(libs.mockk)
    testImplementation(libs.turbine)
    testImplementation(libs.coroutines.test)

    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.compose.ui.test.junit4)
    testImplementation(libs.junit4)
    testRuntimeOnly(libs.junit.vintage.engine)
    testImplementation(libs.robolectric)
    debugImplementation(libs.compose.ui.test.manifest)
}

tasks.withType<Test>().configureEach {
    useJUnitPlatform()
}

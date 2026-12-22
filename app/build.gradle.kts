import java.util.Locale

plugins {
    alias(libs.plugins.android.application)
    id("com.github.jk1.dependency-license-report") version "3.1.5"
}

val releaseStoreFile = providers.environmentVariable("ONYX_KEYSTORE_PATH").orNull
val releaseStorePassword = providers.environmentVariable("ONYX_KEYSTORE_PASSWORD").orNull
val releaseKeyAlias = providers.environmentVariable("ONYX_KEY_ALIAS").orNull
val releaseKeyPassword = providers.environmentVariable("ONYX_KEY_PASSWORD").orNull
val hasReleaseSigning = listOf(
    releaseStoreFile, releaseStorePassword, releaseKeyAlias, releaseKeyPassword
).all { !it.isNullOrBlank() }

// Select one dependency graph per report so shipped runtime and test-only
// dependencies can be reviewed separately. Override with -PlicenseAuditConfiguration=...
val licenseAuditConfiguration = providers.gradleProperty("licenseAuditConfiguration")
    .orElse("releaseRuntimeClasspath")
    .get()

// Public SHA-256 certificate digest of the companion APK, not a signing secret.
// Default is HYDRA's verified release signer; override for local testing if necessary.
val companionPin = providers.gradleProperty("HYDRA_CERT_SHA256")
    .orElse(providers.environmentVariable("HYDRA_CERT_SHA256"))
    .orElse("E0DB6E2AC24D70F186D60C580D823ECC57B565BF922C1315739208AAAF0C16EE").get().trim().replace(":", "").uppercase(Locale.ROOT)
require(companionPin.isEmpty() || companionPin.matches(Regex("[0-9A-F]{64}"))) {
    "HYDRA_CERT_SHA256 must be a SHA-256 signing certificate digest (64 hex digits)."
}

android {
    namespace = "com.onyx.perfmonitor"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        resValue("string", "companion_cert_sha256", companionPin.ifEmpty { "UNCONFIGURED" })
        // No pin means same-signature-only; the placeholder is never a trust wildcard.
        manifestPlaceholders["companionProtection"] = if (companionPin.isEmpty()) "signature" else "signature|knownSigner"
        applicationId = "com.onyx.perfmonitor"
        minSdk = 26
        targetSdk = 37
        versionCode = 27
        versionName = "1.9.3"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = file(releaseStoreFile!!)
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }

    buildTypes {
        release {
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
            proguardFiles("proguard-rules.pro")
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
        resValues = true
        aidl = true
    }
}

// Keep resolved direct and transitive versions stable once lockfiles are generated.
configurations.configureEach {
    resolutionStrategy.activateDependencyLocking()
}

// The license-report plugin does not support Gradle configuration cache yet.
// Run its task with --no-configuration-cache --no-parallel (see README).
licenseReport {
    configurations = arrayOf(licenseAuditConfiguration)
    outputDir = layout.buildDirectory
        .dir("reports/dependency-license/$licenseAuditConfiguration")
        .get()
        .asFile
        .absolutePath
}

// Load Mockito at JVM startup so local tests work with dynamic agent attachment disabled.
val mockito = "org.mockito:mockito-core:5.20.0"
val mockitoAgent = configurations.create("mockitoAgent") {
    isCanBeConsumed = false
    isTransitive = false
}
abstract class MockitoAgentArgs : CommandLineArgumentProvider {
    @get:Classpath
    abstract val jars: ConfigurableFileCollection

    override fun asArguments() = listOf("-javaagent:" + jars.singleFile.absolutePath)
}
val agentArgs = objects.newInstance<MockitoAgentArgs>().apply { jars.from(mockitoAgent) }
tasks.withType<Test>().configureEach {
    jvmArgumentProviders.add(agentArgs)
}

dependencies {
    // Compile-time only: the running Android framework supplies TaskStackListener.
    compileOnly(project(":task-listener-stubs"))
    implementation(libs.androidx.recyclerview)
    implementation(libs.shizuku.api)
    implementation(libs.shizuku.provider)
    // WADB4.1: same versions as the separately tested WADB3 probe.
    implementation("com.github.MuntashirAkon:libadb-android:3.1.1")
    implementation("org.conscrypt:conscrypt-android:2.5.3")
    implementation("org.bouncycastle:bcpkix-jdk15to18:1.81")
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    testImplementation(libs.junit)
    testImplementation(mockito)
    mockitoAgent(mockito)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
}
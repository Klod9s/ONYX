plugins {
    id("com.android.application") version "9.5.1"
}
android {
    namespace = "com.onyx.adbprobe"
    compileSdk { version = release(37) }
    defaultConfig {
        applicationId = "com.onyx.adbprobe"
        minSdk = 30
        targetSdk = 37
        versionCode = 16
        versionName = "WADB3.4.1.1"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
}
configurations.configureEach {
    resolutionStrategy.activateDependencyLocking()
}
dependencies {
    implementation("com.github.MuntashirAkon:libadb-android:3.1.1")
    implementation("org.conscrypt:conscrypt-android:2.5.3")
    implementation("org.bouncycastle:bcpkix-jdk15to18:1.81")
}

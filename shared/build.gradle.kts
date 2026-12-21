import org.jetbrains.kotlin.gradle.plugin.mpp.apple.XCFramework

plugins {
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.kotlin.multiplatform.library)
}
kotlin {
    android {
        namespace = "cz.netkit.shared"
        compileSdk { version = release(37) { minorApiLevel = 1 } }
        minSdk = 29
        // commonTest on the Android target: :shared:testAndroidHostTest.
        withHostTest {}
    }
    jvm()
    jvmToolchain(21)
    // Keep the existing Linux/Android build free of Apple targets by default.
    if (System.getProperty("os.name").startsWith("Mac", ignoreCase = true) ||
        providers.gradleProperty("netkit.ios").orNull == "true"
    ) {
        val xcframework = XCFramework("NetKitShared")
        listOf(iosArm64(), iosSimulatorArm64()).forEach { target ->
            target.binaries.framework {
                baseName = "NetKitShared"
                isStatic = true
                binaryOption("bundleId", "cz.netkit.shared")
                xcframework.add(this)
            }
        }
    }
    sourceSets {
        commonMain.dependencies {
            implementation(libs.coroutines.core)
            implementation(libs.serialization.json)
        }
        commonTest.dependencies {
            implementation(libs.coroutines.test)
            implementation(kotlin("test"))
        }
        jvmTest.dependencies {
            implementation(kotlin("test-testng"))
            implementation(libs.testng)
        }
        getByName("androidHostTest").dependencies {
            implementation(kotlin("test-testng"))
            implementation(libs.testng)
        }
    }
}
tasks.withType<org.gradle.api.tasks.testing.Test>().configureEach {
    useTestNG()
    // Reproducible native diagnostics; production classification must not depend on these texts.
    environment("LC_ALL", "C")
}
// The JVM typography test measures the same strings and fonts as the Android card.
tasks.withType<org.gradle.api.tasks.testing.Test>().matching { it.name == "jvmTest" }.configureEach {
    val resources = rootProject.file("androidApp/src/main/res")
    inputs.files(
        resources.resolve("values/vlna7_diagnostika.xml"), resources.resolve("values-en/vlna7_diagnostika.xml"),
        resources.resolve("font/manrope.ttf"), resources.resolve("font/jetbrains_mono.ttf"),
    ).withPathSensitivity(PathSensitivity.RELATIVE)
}

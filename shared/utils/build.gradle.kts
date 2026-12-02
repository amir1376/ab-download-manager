import buildlogic.createCompileSdkVersion

plugins {
    id(MyPlugins.kotlinMultiplatform)
    id(Plugins.Kotlin.serialization)
    id(Plugins.Android.multiplatformLibrary)
}
kotlin {
    jvm("desktop")
    android {
        compileSdk {
            version = createCompileSdkVersion(libs.versions.androidCompileSdk)
        }
        namespace = "ir.amirab.util"
        minSdk = 26
    }
    sourceSets {
        commonMain.dependencies {
            implementation(libs.kotlin.serialization.json)
            api(libs.okio.okio)
            api(libs.okhttp.okhttp)
            api(libs.kotlin.coroutines.core)
            api(libs.kotlin.datetime)
            api(libs.semver)
            api(libs.arrow.optics)
            api(libs.kermit)
            api("ir.amirab.util:platform:1")
        }
        val desktopMain = getByName("desktopMain")
        desktopMain.dependencies {
            api(libs.jna.platform)

            api(libs.dbusJava.core)
            runtimeOnly(libs.dbusJava.unixSocket)
        }
        androidMain.dependencies {
            implementation(libs.koin.core)
            implementation(libs.androidx.core.ktx)
        }
    }
}

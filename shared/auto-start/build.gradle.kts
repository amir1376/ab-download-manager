import buildlogic.createCompileSdkVersion

plugins {
    id(MyPlugins.kotlinMultiplatform)
    id(Plugins.Android.multiplatformLibrary)
}
kotlin {
    jvm("desktop")
    android {
        compileSdk {
            version = createCompileSdkVersion(libs.versions.androidCompileSdk)
        }
        namespace = "ir.amirab.util.startup"
        minSdk = 26
    }
    sourceSets {
        commonMain.dependencies {
            implementation(project(":shared:utils"))
        }
        val desktopMain = getByName("desktopMain")
        desktopMain.dependencies {
            //    // for windows, we use registry
            implementation(libs.jna.platform)
        }
    }
}

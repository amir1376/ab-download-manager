import buildlogic.CiUtils
import buildlogic.createCompileSdkVersion
import buildlogic.versioning.convertToVersionCode
import buildlogic.versioning.getAppName
import buildlogic.versioning.getAppVersion
import buildlogic.versioning.getAppVersionString
import buildlogic.versioning.getApplicationPackageName
import com.android.build.api.artifact.SingleArtifact
import com.mikepenz.aboutlibraries.plugin.DuplicateMode
import com.mikepenz.aboutlibraries.plugin.DuplicateRule
import ir.amirab.installer.InstallerTargetFormat
import ir.amirab.plugin.common_android.task.SignApkTask
import ir.amirab.plugin.common_android.task.androidEnableFileTypesGeneratorForManifest
import org.gradle.kotlin.dsl.support.uppercaseFirstChar
import java.util.Properties

plugins {
    id(Plugins.Android.application)
    id(MyPlugins.androidBase)
    id(MyPlugins.composeAndroid)
    id(Plugins.ksp)
    id(Plugins.Kotlin.serialization)
    id(Plugins.aboutLibraries)
    id(Plugins.aboutLibrariesAndroid)
}
android {
    compileSdk {
        version = createCompileSdkVersion(libs.versions.androidCompileSdk)
    }
    defaultConfig {
        minSdk = 26
        targetSdk = compileSdk
        applicationId = getApplicationPackageName()
        versionCode = getAppVersion().convertToVersionCode()
        versionName = getAppVersionString()
    }
    namespace = "com.abdownloadmanager.android"
    flavorDimensions += "distribution"
    productFlavors {
        create("standalone") {
            dimension = "distribution"
            isDefault = true
            buildConfigField("boolean", "ENABLE_IN_APP_UPDATES", "true")
        }
        create("fdroid") {
            dimension = "distribution"
            buildConfigField("boolean", "ENABLE_IN_APP_UPDATES", "false")
        }
    }
    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            resValue("string", "app_short_name", "AB DM - Debug")
        }
    }
    buildFeatures {
        compose = true
        buildConfig = true
        resValues = true
    }
}

dependencies {
    implementation(libs.compose.runtime)
    implementation(libs.compose.foundation)
    implementation(libs.androidx.activity.compose)
    implementation(libs.decompose.jbCompose)
    implementation(libs.aboutLibraries.core)
    
    implementation(libs.androidx.camera.camera2)
    implementation(libs.androidx.camera.compose)
    implementation(libs.androidx.camera.lifecycle)
    implementation(libs.zxing.core)
    
    implementation(project(":shared:app"))
    ksp(libs.arrow.opticKsp)
}

aboutLibraries {
    export {
        prettyPrint = true
    }
    library {
        mergePlatformArtifacts = true
        duplicationMode = DuplicateMode.MERGE
        duplicationRule = DuplicateRule.SIMPLE
    }
}

androidEnableFileTypesGeneratorForManifest(
    targetActivityClass = ".pages.add.AddDownloadActivity",
    fileTypesFile = project.layout.projectDirectory.file("filetypes.txt")
)


// ======= begin of GitHub action stuff
val ciDir = CiUtils.getCiDir(project)
androidComponents.onVariants { variant ->
    tasks.register(
        "createReleaseSignedBinary${variant.name.uppercaseFirstChar()}",
        SignApkTask::class
    ) {
        inputDir.set(variant.artifacts.get(SingleArtifact.APK))
        outputDIr.set(project.layout.buildDirectory.dir("generatedSignedApks/${variant.name}"))
        platformToolsVersion.set("36.1.0")
        keystoreUri.set(provider {
            getFromEnvOrProperties("ABDM_KEYSTORE_FILE")
        })
        keystorePassword.set(provider {
            getFromEnvOrProperties("ABDM_KEYSTORE_FILE_PASSWORD")
        })
        keyPassword.set(provider {
            getFromEnvOrProperties("ABDM_KEYSTORE_KEY_PASSWORD")
        })
        keyAlias.set(provider {
            getFromEnvOrProperties("ABDM_KEYSTORE_KEY_ALIAS")
        })
    }
}

val androidBinaries = tasks.register("androidBinaries") {
    val signedApks = listOf(
        "standalone" to tasks.named("createReleaseSignedBinaryStandaloneRelease"),
        "fdroid" to tasks.named("createReleaseSignedBinaryFdroidRelease"),
    ).map { (flavor, task) ->
        flavor to task.map { it.outputs.files.singleFile }
    }
    signedApks.forEach { (_, output) -> inputs.dir(output) }
    outputs.dir(ciDir.binariesDir)
    doLast {
        signedApks.forEach { (flavor, output) ->
            val signedApk = requireNotNull(output.get().listFiles()) {
                "No items found inside folder for $flavor"
            }.first { it.name.endsWith(".apk") }
            val baseName = CiUtils.getTargetFileName(
                getAppName(),
                getAppVersion(),
                InstallerTargetFormat.Apk,
                null,
            )
            val outputFileName = if (flavor == "standalone") {
                baseName
            } else {
                baseName.removeSuffix(".apk") + "_$flavor.apk"
            }
            CiUtils.copyAndHashToDestination(
                src = signedApk,
                destinationFolder = ciDir.binariesDir.get().asFile,
                name = outputFileName,
            )
        }
    }
}

tasks.register(CiUtils.getCreateBinaryFolderForCiTaskName()) {
    dependsOn(androidBinaries)
}


private val localProperties by lazy {
    val file = project.rootProject.projectDir.resolve("local.properties")
    file.inputStream().use {
        Properties().apply { load(it) }
    }
}

fun getFromEnvOrProperties(key: String): String? {
    val string = (System.getenv(key)?.takeIf { it.isNotEmpty() }
        ?: localProperties.getProperty(key))
    return string
}

package buildlogic

import com.android.build.api.dsl.CompileSdkSpec
import com.android.build.api.dsl.CompileSdkVersion
import org.gradle.api.provider.Provider

fun CompileSdkSpec.createCompileSdkVersion(apiLevel: Provider<String>): CompileSdkVersion {
    val parts = apiLevel.get().split('.', limit = 2)
    val major = parts.first().toInt()
    val minor = parts.getOrNull(1)?.toInt() ?: return release(major)

    return release(major) {
        minorApiLevel = minor
    }
}

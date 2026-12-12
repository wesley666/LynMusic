import org.gradle.api.DefaultTask
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.TaskAction
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

val sharedVersionConfig = rootProject.readSharedVersionConfig()
val sharedAppVersionCode = sharedVersionConfig.getValue("APP_VERSION_CODE").toInt()
val sharedAppVersionName = sharedVersionConfig.getValue("APP_VERSION_NAME")

plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.androidKmpLibrary)
    alias(libs.plugins.composeCompiler)
}

abstract class GenerateBuildMetadataTask : DefaultTask() {
    @get:Input
    abstract val appVersionName: Property<String>

    @get:Input
    abstract val appVersionCode: Property<Int>

    @get:OutputDirectory
    abstract val outputDirectory: DirectoryProperty

    @TaskAction
    fun generate() {
        val buildTimeUtc = BUILD_TIMESTAMP_FORMATTER.format(Instant.now())
        val versionName = appVersionName.get()
        val versionCode = appVersionCode.get()
        val outputFile = outputDirectory.file("top/iwesley/lyn/music/core/model/BuildMetadata.kt")
            .get()
            .asFile
        outputFile.parentFile.mkdirs()
        outputFile.writeText(
            """
            package top.iwesley.lyn.music.core.model

            object BuildMetadata {
                const val appVersionName = ${versionName.asKotlinStringLiteral()}
                const val appVersionCode = $versionCode
                const val versionDisplay = ${"$versionName ($versionCode)".asKotlinStringLiteral()}
                const val buildTimeUtc = ${buildTimeUtc.asKotlinStringLiteral()}
            }
            """.trimIndent()
        )
    }

    private fun String.asKotlinStringLiteral(): String =
        buildString {
            append('"')
            this@asKotlinStringLiteral.forEach { character ->
                when (character) {
                    '\\' -> append("\\\\")
                    '"' -> append("\\\"")
                    '\n' -> append("\\n")
                    else -> append(character)
                }
            }
            append('"')
        }

    private companion object {
        val BUILD_TIMESTAMP_FORMATTER: DateTimeFormatter =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss 'UTC'")
                .withZone(ZoneOffset.UTC)
    }
}

val generateBuildMetadata = tasks.register<GenerateBuildMetadataTask>("generateBuildMetadata") {
    appVersionName.set(sharedAppVersionName)
    appVersionCode.set(sharedAppVersionCode)
    outputDirectory.set(layout.buildDirectory.dir("generated/source/buildMetadata/commonMain/kotlin"))
    outputs.upToDateWhen { false }
}

kotlin {
    jvmToolchain(21)

    android {
        namespace = "top.iwesley.lyn.music.shared.core"
        compileSdk { useLynSdk(libs.versions.android.compileSdk, libs.versions.android.compileSdkMinor) }
        minSdk = libs.versions.android.minSdk.get().toInt()
        androidResources.enable = true
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_21)
        }
        withHostTest {
            isIncludeAndroidResources = true
            targetSdk { version = release(libs.versions.android.minSdk.get().toInt()) }
        }
    }

    jvm {
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_21)
        }
    }

    sourceSets {
        // These shared fixtures are compiled only into test source sets.
        listOf("commonTest", "jvmTest", "androidHostTest").forEach { sourceSetName ->
            named(sourceSetName) {
                kotlin.srcDir(rootProject.file("tools/test-fixtures/src/$sourceSetName/kotlin"))
            }
        }
        named("androidHostTest") {
            dependencies {
                implementation(libs.robolectric)
            }
        }
        val jvmAndAndroidMain = create("jvmAndAndroidMain") {
            dependsOn(commonMain.get())
            dependencies {
                implementation(libs.smbj)
                // Samba share enumeration (srvsvc); Gradle resolves its smbj to the version above.
                implementation(libs.smbjRpc)
                // OkHttp (via Ktor's engine, which the apps already ship) for signed media streams: unlike
                // HttpURLConnection, a call can be cancelled from another thread while its body read is blocked.
                implementation(libs.ktor.client.okhttp)
            }
        }
        androidMain.get().dependsOn(jvmAndAndroidMain)
        jvmMain.get().dependsOn(jvmAndAndroidMain)
        commonMain.dependencies {
            api(project(":shared:resources"))
            api(libs.compose.runtime)
            implementation(libs.kotlinx.coroutines.core)
            implementation(libs.ktor.client.core)
        }
        jvmTest.dependencies {
            implementation(compose.desktop.currentOs)
        }
        commonTest.dependencies {
            implementation(libs.kotlin.test)
            implementation(libs.kotlinx.coroutines.test)
        }
    }
}

kotlin.sourceSets.named("commonMain") {
    kotlin.srcDir(generateBuildMetadata)
}

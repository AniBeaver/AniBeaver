import org.gradle.api.artifacts.component.ModuleComponentIdentifier
import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import org.jetbrains.kotlin.gradle.ExperimentalKotlinGradlePluginApi
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.androidApplication)
    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.composeCompiler)
    alias(libs.plugins.composeHotReload)
    alias(libs.plugins.kotlinxSerialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.androidx.room)
}

kotlin {
    androidTarget {
        @OptIn(ExperimentalKotlinGradlePluginApi::class)
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_11)
        }
    }

    /*
    listOf(
        iosX64(),
        iosArm64(),
        iosSimulatorArm64()
    ).forEach { iosTarget ->
        iosTarget.binaries.framework {
            baseName = "ComposeApp"
            isStatic = true
        }
    }
     */

    jvm("desktop")

    sourceSets {
        val desktopMain by getting
        val ktor_version = "3.2.3"

        androidMain.dependencies {
            implementation(compose.preview)
            implementation(libs.androidx.activity.compose)
            implementation(libs.ktor.client.okhttp)
            implementation(libs.kotlinx.coroutines.android)
            implementation("com.liftric:kvault:1.12.0")
        }
        commonMain.dependencies {
            implementation(compose.runtime)
            implementation(compose.foundation)
            implementation(compose.material3)
            implementation(compose.ui)
            implementation(compose.components.resources)
            implementation(compose.components.uiToolingPreview)
            implementation(libs.androidx.lifecycle.viewmodel)
            implementation(libs.androidx.lifecycle.runtimeCompose)
            implementation(libs.navigation.compose)

            implementation(libs.ktor.client.core)
            implementation("io.ktor:ktor-server-core:${ktor_version}")
            implementation("io.ktor:ktor-server-cio:${ktor_version}")
            implementation("io.ktor:ktor-client-cio:${ktor_version}")
            implementation("io.ktor:ktor-client-content-negotiation:${ktor_version}")
            implementation("io.ktor:ktor-server-content-negotiation:${ktor_version}")
            implementation("io.ktor:ktor-serialization-kotlinx-json:${ktor_version}")

            implementation("io.coil-kt.coil3:coil-compose:3.3.0")
            implementation("io.coil-kt.coil3:coil-network-okhttp:3.3.0")

            implementation(libs.androidx.room.runtime)
            implementation(libs.androidx.sqlite.bundled)

            implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.8.1")
            implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.7.3")
            implementation("org.jetbrains.compose.material3:material3-window-size-class:1.7.3")
            implementation("org.jetbrains.compose.material:material-icons-core:1.7.3")
            implementation("org.jetbrains.compose.material:material-icons-extended:1.7.3")

            implementation("io.insert-koin:koin-core:4.1.0")

            implementation("io.github.vinceglb:filekit-core:0.12.0")
            implementation("io.github.vinceglb:filekit-dialogs:0.12.0")
            implementation("io.github.vinceglb:filekit-dialogs-compose:0.12.0")
            implementation("io.github.vinceglb:filekit-coil:0.12.0")

            implementation("com.github.skydoves:colorpicker-compose:1.1.2")
        }
        commonTest.dependencies {
            implementation(libs.kotlin.test)
        }
        desktopMain.dependencies {
            implementation(compose.desktop.currentOs)
            implementation(libs.kotlinx.coroutinesSwing)
            implementation("org.netbeans.api:org-netbeans-modules-keyring:RELEASE260")
            implementation("org.netbeans.modules:org-netbeans-modules-keyring-impl:RELEASE260")
            implementation("org.netbeans.api:org-openide-util-lookup:RELEASE260")
            implementation("net.java.dev.jna:jna:5.14.0")
            implementation("net.java.dev.jna:jna-platform:5.14.0")
        }
    }
}

android {
    namespace = "org.anibeaver.anibeaver"
    compileSdk = libs.versions.android.compileSdk.get().toInt()

    lint {
        disable += "NullSafeMutableLiveData"
    }

    defaultConfig {
        applicationId = "org.anibeaver.anibeaver"
        minSdk = libs.versions.android.minSdk.get().toInt()
        targetSdk = libs.versions.android.targetSdk.get().toInt()
        versionCode = 2
        versionName = "0.4.0"
    }
    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
    buildTypes {
        getByName("release") {
            isMinifyEnabled = false
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
}

abstract class SkikoRuntimeAlignment : ComponentMetadataRule {
    override fun execute(context: ComponentMetadataContext) = with(context.details) {
        if (id.group == "org.jetbrains.skiko" &&
            (id.name == "skiko-awt" || id.name.startsWith("skiko-awt-runtime-"))
        ) {
            belongsTo("org.jetbrains.skiko:skiko-awt-alignment:${id.version}")
        }
    }
}

dependencies {
    // Compose selects the platform artifact; transitive UI updates can independently
    // select a newer skiko-awt. Keep their JNI ABI aligned without pinning either version.
    components.all<SkikoRuntimeAlignment>()

    debugImplementation(compose.uiTooling)

    add("kspAndroid", libs.androidx.room.compiler)
    add("kspDesktop", libs.androidx.room.compiler)
}

room {
    schemaDirectory("$projectDir/schemas")
}

val desktopSkikoArtifacts = configurations.named("desktopRuntimeClasspath").get().incoming.artifactView {
    componentFilter { it is ModuleComponentIdentifier && it.group == "org.jetbrains.skiko" }
}.artifacts.resolvedArtifacts.map { artifacts ->
    artifacts.map { it.id.componentIdentifier as ModuleComponentIdentifier }
        .associate { it.module to it.version }
}

val verifyDesktopSkikoRuntime by tasks.registering {
    group = "verification"
    description = "Checks that the desktop Skiko JVM and platform-native artifacts have the same version."
    inputs.property("skikoArtifacts", desktopSkikoArtifacts)
    doLast {
        @Suppress("UNCHECKED_CAST")
        val skiko = inputs.properties.getValue("skikoArtifacts") as Map<String, String>
        val awt = skiko["skiko-awt"]
        val native = skiko.filterKeys { it.startsWith("skiko-awt-runtime-") }
        check(awt != null && native.size == 1 && native.values.single() == awt) {
            "Expected one Skiko platform runtime matching skiko-awt on desktopRuntimeClasspath; found $skiko"
        }
        logger.lifecycle("Verified Skiko desktop runtime: skiko-awt:$awt and $native")
    }
}

tasks.matching { it.name == "desktopTest" || it.name == "checkRuntime" }.configureEach {
    dependsOn(verifyDesktopSkikoRuntime)
}

compose.desktop {
    application {
        mainClass = "org.anibeaver.anibeaver.MainKt"

        nativeDistributions {
            val os = System.getProperty("os.name").lowercase()

            val formats = when {
                os.contains("mac") -> listOf(TargetFormat.Dmg)
                os.contains("win") -> listOf(TargetFormat.Msi, TargetFormat.Exe)
                else -> listOf(TargetFormat.AppImage)
            }

            targetFormats(*formats.toTypedArray())


            packageName = "AniBeaver"
            packageVersion = "0.4.0"

            modules("java.instrument", "java.management", "jdk.unsupported")
            if (os.contains("linux")) {
                // The FileKit XDG portal's Unix socket authentication needs UnixSystem.
                modules("jdk.security.auth")
            }

            windows {
                menuGroup = "AniBeaver"
                upgradeUuid = "a1b2c3d4-e5f6-7a8b-9c0d-e1f2a3b4c5d6"
                iconFile.set(project.file("src/desktopMain/resources/abvr_icon.ico"))
            }

            macOS {
                bundleID = "org.anibeaver.anibeaver"
                // Keep the macOS package version increasing from the existing 1.3.0.
                packageVersion = "1.4.0"
                iconFile.set(project.file("src/desktopMain/resources/abvr_icon.icns"))
            }


            linux {
                packageName = "anibeaver"
                iconFile.set(project.file("src/desktopMain/resources/abvr_icon.png"))
            }
        }

        buildTypes.release.proguard {
            isEnabled.set(false)
        }

        jvmArgs += "-Dapple.awt.application.appearance=NSAppearanceNameDarkAqua"
    }
}

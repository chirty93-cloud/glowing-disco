plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.example"
    compileSdk { version = release(37) { minorApiLevel = 2 } }


    defaultConfig {
        applicationId = "com.aistudio.magicposer.kqmzxv"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "1.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        create("debugConfig") {
            storeFile = rootProject.file("debug.keystore").takeIf { it.isFile }
                ?: signingConfigs.getByName("debug").storeFile
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("debugConfig")
        }
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("debugConfig")
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }

    buildFeatures {
        compose = true
    }
}

abstract class PrepareWorkingDirModelsTask : DefaultTask() {
    @get:Internal
    abstract val modelsSourceDir: DirectoryProperty

    @get:InputFiles
    @get:Optional
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val modelsSubdirFiles: ConfigurableFileCollection

    @get:InputFiles
    @get:Optional
    @get:PathSensitive(PathSensitivity.NAME_ONLY)
    abstract val rootWorkingDirFiles: ConfigurableFileCollection

    @get:OutputDirectory
    abstract val outputAssetsDir: DirectoryProperty

    @TaskAction
    fun syncModels() {
        val outRoot = outputAssetsDir.get().asFile
        val modelsOut = File(outRoot, "models")
        if (modelsOut.exists()) {
            modelsOut.deleteRecursively()
        }
        modelsOut.mkdirs()

        val rootModelsDir = modelsSourceDir.asFile.orNull
        modelsSubdirFiles.files.forEach { file ->
            if (file.isFile) {
                val rel = rootModelsDir?.let { file.relativeToOrNull(it)?.path } ?: file.name
                val target = File(modelsOut, rel)
                target.parentFile?.mkdirs()
                file.copyTo(target, overwrite = true)
            }
        }

        rootWorkingDirFiles.files.forEach { file ->
            if (file.isFile) {
                val target = File(modelsOut, file.name)
                if (!target.exists()) {
                    file.copyTo(target, overwrite = true)
                }
            }
        }
    }
}

val syncPreparedModels = tasks.register<PrepareWorkingDirModelsTask>("syncPreparedModels") {
    val modelsDir = rootProject.file("models")
    modelsSourceDir.set(modelsDir)
    if (modelsDir.exists()) {
        modelsSubdirFiles.from(
            fileTree(modelsDir) {
                include("**/*.glb", "**/*.GLB", "**/*.fbx", "**/*.FBX")
            }
        )
    }
    rootWorkingDirFiles.from(
        fileTree(rootProject.projectDir) {
            include("*.glb", "*.GLB", "*.fbx", "*.FBX")
        }
    )
    outputAssetsDir.set(layout.buildDirectory.dir("generated/prepared_models_assets"))
}

androidComponents {
    onVariants { variant ->
        variant.sources.assets?.addGeneratedSourceDirectory(
            syncPreparedModels,
            PrepareWorkingDirModelsTask::outputAssetsDir
        )
    }
}

dependencies {
    androidTestImplementation(libs.androidx.test.runner)
    implementation(libs.lz4)
    testImplementation(libs.junit)
    testImplementation(libs.json)
    testImplementation(libs.coroutines.test)

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)
}

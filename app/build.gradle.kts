import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt.android)
    alias(libs.plugins.androidx.room)
}

// why: la firma de release se lee de keystore.properties (ignorado por git) para no embeber secretos — #19
val keystorePropertiesFile = rootProject.file("keystore.properties")
val hasReleaseKeystore = keystorePropertiesFile.exists()
val keystoreProperties = Properties().apply {
    if (hasReleaseKeystore) {
        keystorePropertiesFile.inputStream().use { this.load(it) }
    }
}
val keystoreKeys = listOf("storeFile", "storePassword", "keyAlias", "keyPassword")
val completeReleaseKeystore = hasReleaseKeystore &&
    keystoreKeys.none { keystoreProperties.getProperty(it).isNullOrBlank() }

// why: sin keystore.properties el release falla explícitamente en vez de firmarse con la clave debug — #19
gradle.taskGraph.whenReady {
    val buildsRelease = allTasks.any { it.project.path == project.path && it.name.contains("Release") }
    if (buildsRelease) {
        if (!hasReleaseKeystore) {
            throw GradleException(
                "No se puede compilar release: falta ${keystorePropertiesFile.absolutePath}. " +
                    "Creá keystore.properties con storeFile, storePassword, keyAlias y keyPassword " +
                    "(ver docs/RELEASE.md).",
            )
        }
        val missingKeys = keystoreKeys
            .filter { keystoreProperties.getProperty(it).isNullOrBlank() }
        if (missingKeys.isNotEmpty()) {
            throw GradleException(
                "keystore.properties incompleto: faltan ${missingKeys.joinToString()}. " +
                    "Ver docs/RELEASE.md.",
            )
        }
        if (!rootProject.file(keystoreProperties.getProperty("storeFile")).exists()) {
            throw GradleException(
                "El keystore de release no existe: ${rootProject.file(keystoreProperties.getProperty("storeFile"))}. " +
                    "Ver docs/RELEASE.md.",
            )
        }
    }
}

android {
    namespace = "com.medvet.android"
    compileSdk {
        version = release(37)
    }

    // Permite apuntar el build debug a otra URL sin tocar el código: -PmedvetBaseUrl=http://192.168.0.10:8000/
    val debugBaseUrl = (findProperty("medvetBaseUrl") as String?) ?: "http://10.0.2.2:8000/"

    defaultConfig {
        applicationId = "com.medvet.android"
        minSdk = 26
        targetSdk = 37
        versionCode = 1
        versionName = "0.1.0"

        // why: HiltTestApplication reemplaza a MedVetApp en los tests instrumentados — #18
        testInstrumentationRunner = "com.medvet.android.HiltTestRunner"
    }

    // why: LanguageStore cambia el idioma en runtime (es-MX / pt-BR); sin desactivar el split por
    // idioma, Play elimina del AAB los recursos que no coinciden con el idioma del sistema — #114
    bundle {
        language {
            enableSplit = false
        }
    }

    signingConfigs {
        if (completeReleaseKeystore) {
            create("release") {
                storeFile = rootProject.file(keystoreProperties.getProperty("storeFile"))
                storePassword = keystoreProperties.getProperty("storePassword")
                keyAlias = keystoreProperties.getProperty("keyAlias")
                keyPassword = keystoreProperties.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
            buildConfigField("String", "MEDVET_BASE_URL", "\"$debugBaseUrl\"")
        }
        release {
            if (completeReleaseKeystore) {
                signingConfig = signingConfigs.getByName("release")
            }
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            buildConfigField(
                "String",
                "MEDVET_BASE_URL",
                "\"https://api-production-50877cbf.up.railway.app/\"",
            )
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    testOptions {
        unitTests {
            // Robolectric necesita recursos y assets reales para abrir SQLite en JVM (Room testing).
            isIncludeAndroidResources = true
        }
    }
    sourceSets {
        // why: MigrationTestHelper lee los esquemas exportados desde assets. Los tests unitarios de
        // Robolectric usan los assets fusionados de la variante debug, así que el directorio de
        // esquemas se agrega sólo ahí (no viaja en release).
        getByName("debug").assets.srcDir("$projectDir/schemas")
    }
}

room {
    schemaDirectory("$projectDir/schemas")
}

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.core)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.coil.compose)
    implementation(libs.androidx.camera.core)
    implementation(libs.androidx.camera.camera2)
    implementation(libs.androidx.camera.lifecycle)
    implementation(libs.androidx.camera.view)
    implementation(libs.mlkit.barcode.scanning)

    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    implementation(libs.androidx.hilt.lifecycle.viewmodel.compose)
    implementation(libs.androidx.hilt.work)
    ksp(libs.androidx.hilt.compiler)
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)

    implementation(platform(libs.okhttp.bom))
    implementation(libs.okhttp)
    implementation(libs.okhttp.logging.interceptor)
    implementation(libs.retrofit)
    implementation(libs.retrofit.converter.kotlinx.serialization)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.turbine)
    testImplementation(platform(libs.okhttp.bom))
    testImplementation(libs.okhttp.mockwebserver3)
    testImplementation(libs.androidx.room.testing)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)

    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.hilt.android.testing)
    // why: el módulo procesa Hilt con KSP; el componente de test se genera aparte del de producción — #18
    kspAndroidTest(libs.hilt.compiler)

    debugImplementation(libs.androidx.compose.ui.test.manifest)
    debugImplementation(libs.androidx.compose.ui.tooling)
}

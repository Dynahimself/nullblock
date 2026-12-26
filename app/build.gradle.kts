import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "dev.dyna.nullblock"
    compileSdk = 37
    buildToolsVersion = "36.0.0"
    defaultConfig {
        applicationId = namespace
        minSdk = 26
        targetSdk = 36
        versionCode = 2
        versionName = "2.0.0"
    }
    buildTypes.getByName("release") {
        isMinifyEnabled = true
        isShrinkResources = true
        proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
    }
    val credentials = File(System.getProperty("user.home"), ".config/nullblock/keystore.properties")
    val secret = providers.environmentVariable("NULLBLOCK_SIGNING_SECRET").orNull
    if (credentials.isFile && secret != null) {
        val props = Properties().apply { credentials.inputStream().use { load(it) } }
        signingConfigs.create("localRelease") {
            storeFile = file(props.getProperty("storeFile"))
            keyAlias = props.getProperty("keyAlias")
            storePassword = secret
            keyPassword = secret
        }
        buildTypes.getByName("release").signingConfig = signingConfigs.getByName("localRelease")
    }
    // Compose ships this prebuilt shared object without a local NDK dependency.
    packaging.jniLibs.keepDebugSymbols += "**/libandroidx.graphics.path.so"
    buildFeatures { compose = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    testOptions {
        unitTests.isIncludeAndroidResources = true
        unitTests.all {
            it.maxHeapSize = "1536m"
            it.systemProperty("robolectric.dependency.repo.url", "https://repo.maven.apache.org/maven2")
            it.environment.remove("NULLBLOCK_SIGNING_SECRET")
            val folder = if (it.name == "testDebugUnitTest") "screenshots" else "screenshots-${it.name}"
            val screenshots = layout.buildDirectory.dir(folder)
            it.outputs.dir(screenshots)
            it.systemProperty("screenshots", screenshots.get().asFile)
            it.testLogging { events("failed", "standardOut") }
        }
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2025.10.01"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    debugImplementation("androidx.compose.ui:ui-tooling")
    implementation("androidx.activity:activity-compose:1.11.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    // Android supplies org.json. JVM-only tests use its standalone implementation.
    testImplementation("org.json:json:20250517")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.16.1")
}

if (providers.gradleProperty("composeCompilerReports").orNull.toBoolean()) {
    composeCompiler {
        val reports = layout.buildDirectory.dir("compose_compiler")
        metricsDestination.set(reports)
    }
    // The plugin separates module metrics by variant, but otherwise each Kotlin
    // compilation (including unit tests) overwrites the same class and CSV reports.
    tasks.withType<org.jetbrains.kotlin.gradle.tasks.KotlinCompile>().configureEach {
        val folder = layout.buildDirectory.dir("compose_compiler/$name").get().asFile
        compilerOptions.freeCompilerArgs.addAll("-P",
            "plugin:androidx.compose.compiler.plugins.kotlin:reportsDestination=$folder")
    }
}

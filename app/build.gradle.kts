import java.util.Properties

plugins { id("com.android.application") }

// Версія для локальної збірки. На GitHub її задає тег: v1.4.1 → 1.4.1 і номер збірки (release.yml).
val version = "1.6.2"
val versionNumber = version.split('.').map(String::toInt).let { (major, minor, patch) -> major * 1_000_000 + minor * 10_000 + patch * 100 }

// Ключ підпису: змінні середовища (секрети GitHub), інакше keystore.properties. Без нього release
// підписується debug-ключем, тобто годиться для перевірки на телефоні, але не для публікації.
val keystore = Properties().apply {
    rootProject.file("keystore.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) }
    for ((env, key) in mapOf("RELEASE_STORE_FILE" to "storeFile", "RELEASE_STORE_PASSWORD" to "storePassword", "RELEASE_KEY_ALIAS" to "keyAlias", "RELEASE_KEY_PASSWORD" to "keyPassword"))
        System.getenv(env)?.trim()?.takeIf { it.isNotEmpty() }?.let { setProperty(key, it) }
}
val hasReleaseKey = listOf("storeFile", "storePassword", "keyAlias", "keyPassword").all { !keystore.getProperty(it).isNullOrBlank() }

android {
    namespace = "ua.onestyle.widgets"
    compileSdk = 37

    defaultConfig {
        applicationId = "ua.onestyle.widgets"
        minSdk = 31
        targetSdk = 37
        versionCode = providers.gradleProperty("ciVersionCode").orNull?.toInt() ?: versionNumber
        versionName = providers.gradleProperty("ciVersionName").orNull ?: version
    }

    androidResources { localeFilters += listOf("en", "uk") }

    signingConfigs {
        if (hasReleaseKey) create("release") {
            storeFile = rootProject.file(keystore.getProperty("storeFile"))
            storePassword = keystore.getProperty("storePassword")
            keyAlias = keystore.getProperty("keyAlias")
            keyPassword = keystore.getProperty("keyPassword")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    lint {
        // Розміри у віджеті свідомо в dp: як в оригіналі, вони не залежать від масштабу шрифту системи
        disable += listOf("SpUsage", "HardcodedText", "UseCompoundDrawables")
    }

    testOptions.unitTests {
        isIncludeAndroidResources = true
        all {
            it.maxHeapSize = "2g"
            it.maxParallelForks = 3
            it.systemProperty("shots", layout.buildDirectory.dir("shots").get().asFile.path)
            it.testLogging { showStandardStreams = true; exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL }
        }
    }
}

dependencies {
    implementation("androidx.appcompat:appcompat:1.8.0")
    implementation("com.google.android.material:material:1.14.0")
    implementation("androidx.work:work-runtime:2.12.0")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.18.1")
    testImplementation("androidx.work:work-testing:2.12.0")
}

// Ключ подписи release-сборки берётся из переменных окружения (в CI — из секретов GitHub)
// или из ~/.gradle/gradle.properties. В репозитории ключ не хранится.
fun signingValue(env: String, prop: String): String? =
    System.getenv(env)?.takeIf { it.isNotBlank() } ?: (project.findProperty(prop) as String?)?.takeIf { it.isNotBlank() }

val releaseKeystore = signingValue("NEXO_KEYSTORE_FILE", "nexo.keystore.file")

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

android {
    namespace = "app.nexo.vpn"
    compileSdk = 35

    defaultConfig {
        applicationId = "app.nexo.vpn"
        minSdk = 29 // Android 10+
        targetSdk = 35
        // Версию задаёт workflow релиза по тегу vX.Y.Z; локальные и CI-сборки — 1.0.0
        versionCode = System.getenv("NEXO_VERSION_CODE")?.toIntOrNull() ?: 1
        versionName = System.getenv("NEXO_VERSION_NAME")?.takeIf { it.isNotBlank() } ?: "1.0.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        // Скриншоты упавших тестов сохраняются через TestStorage и забираются в build/outputs
        testInstrumentationRunnerArguments["useTestStorageService"] = "true"
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
        animationsDisabled = true
    }

    splits {
        abi {
            isEnable = true
            reset()
            include("arm64-v8a", "armeabi-v7a", "x86_64")
            isUniversalApk = true
        }
    }

    signingConfigs {
        if (releaseKeystore != null) {
            create("release") {
                storeFile = file(releaseKeystore)
                storePassword = signingValue("NEXO_KEYSTORE_PASSWORD", "nexo.keystore.password")
                keyAlias = signingValue("NEXO_KEY_ALIAS", "nexo.key.alias")
                keyPassword = signingValue("NEXO_KEY_PASSWORD", "nexo.key.password")
            }
        }
    }

    buildTypes {
        debug {
            // Отладочная сборка (и тесты в CI) может загружать подписки по HTTP — тестовый сервер без TLS
            buildConfigField("boolean", "ALLOW_CLEARTEXT_SUBSCRIPTIONS", "true")
            // Debug подписан другим ключом: обновление из релиза поверх него всё равно не встанет
            buildConfigField("boolean", "UPDATES_ENABLED", "false")
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            buildConfigField("boolean", "ALLOW_CLEARTEXT_SUBSCRIPTIONS", "false")
            buildConfigField("boolean", "UPDATES_ENABLED", "true")
            // Без ключа release-APK собирается неподписанным (app-*-release-unsigned.apk).
            // Отладочный ключ для релиза больше не используется.
            signingConfig = signingConfigs.findByName("release")
        }
        // Проверка R8 в CI: та же минифицированная сборка, что и release, но с отладочной подписью,
        // чтобы её можно было установить на эмулятор. Не для распространения.
        create("r8check") {
            initWith(getByName("release"))
            signingConfig = signingConfigs.getByName("debug")
            buildConfigField("boolean", "UPDATES_ENABLED", "false")
            matchingFallbacks += listOf("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    androidResources {
        // geoip.dat/geosite.dat копируются из APK как есть
        noCompress += listOf("dat")
    }
    packaging {
        jniLibs { useLegacyPackaging = true }
    }
}

dependencies {
    // Ядро Xray (libv2ray.aar из 2dust/AndroidLibXrayLite) — скачивается scripts/fetch-deps.sh
    implementation(fileTree(mapOf("dir" to "libs", "include" to listOf("*.aar", "*.jar"))))

    val composeBom = platform("androidx.compose:compose-bom:2026.12.00")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    debugImplementation("androidx.compose.ui:ui-tooling")

    implementation("androidx.core:core-ktx:1.20.0")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")

    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.13.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")

    // Фоновое обновление подписок
    implementation("androidx.work:work-runtime-ktx:2.12.0")

    implementation("com.journeyapps:zxing-android-embedded:4.3.0")

    // Слой 1: проверка логики на JVM (Robolectric имитирует Android)
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.18.1")
    testImplementation("androidx.test:core:1.6.1")

    // Слой 2: тесты на эмуляторах
    androidTestImplementation(composeBom)
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
    androidTestImplementation("androidx.test:core-ktx:1.6.1")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test:rules:1.6.1")
    androidTestImplementation("androidx.test.ext:junit-ktx:1.2.1")
    androidTestImplementation("androidx.test.services:storage:1.5.0")
    androidTestUtil("androidx.test.services:test-services:1.5.0")
}

import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// 서명 키 위치: 환경변수 DOLPHIN_KEYSTORE_PROPS 또는 dolphin-app/keystore.properties (둘 다 Git 제외)
val keyPropsFile = System.getenv("DOLPHIN_KEYSTORE_PROPS")?.let { file(it) }
    ?: rootProject.file("keystore.properties")
val keyProps = Properties().apply {
    if (keyPropsFile.exists()) keyPropsFile.inputStream().use { load(it) }
}

android {
    namespace = "kr.mydolphin.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "kr.mydolphin.app"
        minSdk = 29
        targetSdk = 29
        versionCode = 1
        versionName = "0.1.0"
    }

    signingConfigs {
        if (keyPropsFile.exists()) create("own") {
            storeFile = keyPropsFile.resolveSibling(keyProps.getProperty("storeFile"))
            storePassword = keyProps.getProperty("storePassword")
            keyAlias = keyProps.getProperty("keyAlias")
            keyPassword = keyProps.getProperty("keyPassword")
        }
    }

    buildTypes {
        release {
            // 보조 프로그램이 클래스 이름으로 실행되므로 난독화하지 않는다.
            isMinifyEnabled = false
            signingConfig = signingConfigs.findByName("own")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    // 개인용이며 스토어에 올리지 않는다. 차량이 API 29라 target도 29로 둔다.
    lint { disable += setOf("ExpiredTargetSdkVersion", "SetTextI18n", "PrivateApi", "GradleDependency") }
}

kotlin { jvmToolchain(21); compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }

dependencies { testImplementation("junit:junit:4.13.2") }

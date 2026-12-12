plugins {
    id("com.android.application")
}

dependencies {
    implementation("androidx.webkit:webkit:1.11.0")
}

android {
    namespace = "com.bon.dawonplug"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.bon.dawonplug"
        minSdk = 26
        targetSdk = 34
        versionCode = 12
        versionName = "0.1.11"
    }

    // 서명 키는 저장소에 두지 않는다. 시크릿(KEYSTORE_BASE64, KEYSTORE_PASSWORD)이 있으면
    // GitHub Actions가 app/release.p12 를 만들어 release로 서명한다. 없으면 debug 빌드로 대체한다.
    signingConfigs {
        create("release") {
            storeFile = file("release.p12")
            storeType = "PKCS12"
            storePassword = System.getenv("KEYSTORE_PASSWORD") ?: ""
            keyAlias = "dryer"
            keyPassword = System.getenv("KEYSTORE_PASSWORD") ?: ""
        }
    }

    buildTypes {
        getByName("release") {
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = signingConfigs.getByName("release")
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    lint {
        checkReleaseBuilds = false
        abortOnError = false
    }
}

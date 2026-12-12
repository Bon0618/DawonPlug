plugins {
    id("com.android.application")
}

dependencies {
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
}

android {
    namespace = "com.bon.dawonplug"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.bon.dawonplug"
        minSdk = 26
        targetSdk = 34
        versionCode = 38
        versionName = "0.4.10"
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

    // 의존성 메타데이터·불필요한 META-INF 파일을 APK에서 뺀다.
    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }

    packaging {
        resources.excludes += listOf("META-INF/**", "kotlin/**", "**.properties", "**.bin")
    }

    lint {
        checkReleaseBuilds = false
        abortOnError = false
    }
}

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.ju78young.tdworklog"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.ju78young.tdworklog"
        minSdk = 26
        targetSdk = 34
        versionCode = 10103
        versionName = "1.1.3"
        // ML Kit 네이티브 라이브러리가 ABI마다 7~12MB라, 실제 폰용 두 가지만 담아 APK를 줄인다
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
    }

    buildFeatures {
        buildConfig = true
    }

    buildTypes {
        debug {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("debug")
        }
        release {
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // 개인용 배포라 디버그 키로 서명한다(같은 키로 계속 올려 덮어쓰기 업데이트가 되게)
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    signingConfigs {
        getByName("debug") {
            val candidates = listOfNotNull(
                System.getenv("TDWORKLOG_KEYSTORE"),
                System.getenv("HOME")?.let { "$it/.android/debug.keystore" }
            )
            val store = candidates.map { File(it) }.firstOrNull { it.exists() }
            if (store != null) {
                storeFile = store
                storePassword = "android"
                keyAlias = "androiddebugkey"
                keyPassword = "android"
                logger.lifecycle("서명 키: ${store.absolutePath}")
            } else {
                logger.warn("디버그 키스토어를 찾지 못했습니다 — 기본 서명을 사용합니다")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
        unitTests.all { t ->
            // 이 작업 환경에는 HOME 이 없어 Robolectric 이 다운로드 잠금 파일을 만들지 못한다
            val roboHome = File(rootProject.projectDir, ".robo-home").apply { mkdirs() }
            t.systemProperty("user.home", roboHome.absolutePath)
            // /tmp 가 128MB(tmpfs)뿐이라 Robolectric 네이티브 런타임·SQLite 임시 파일이 차서 실패한다
            val tmp = File("/workspace/tmp/tdtest").apply { mkdirs() }
            t.systemProperty("java.io.tmpdir", tmp.absolutePath)
        }
    }

    packaging {
        resources.excludes += setOf("META-INF/DEPENDENCIES", "META-INF/LICENSE*", "META-INF/NOTICE*")
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.12.0")
    implementation("androidx.activity:activity-ktx:1.8.2")
    implementation("androidx.exifinterface:exifinterface:1.0.0")
    // 명함 사진 글자 읽기 — ML Kit 한국어 모델을 앱에 내장해 인터넷 없이 기기 안에서 읽는다
    implementation("com.google.mlkit:text-recognition-korean:16.0.1")

    testImplementation("junit:junit:4.13.2")
    // 화면·DB 를 실제 안드로이드 런타임 흉내로 돌려 보는 테스트
    testImplementation("org.robolectric:robolectric:4.11.1")
    testImplementation("androidx.test:core:1.5.0")
    // 단위 테스트에서도 앱과 같은 org.json 구현을 쓴다
    testImplementation("org.json:json:20240303")
}

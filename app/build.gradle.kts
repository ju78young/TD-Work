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
        versionCode = 10101
        versionName = "1.1.1"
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
    // 구글 로그인은 Chrome Custom Tabs(실제 브라우저)에서 받는다
    implementation("androidx.browser:browser:1.7.0")

    testImplementation("junit:junit:4.13.2")
    // 화면·DB 를 실제 안드로이드 런타임 흉내로 돌려 보는 테스트
    testImplementation("org.robolectric:robolectric:4.11.1")
    testImplementation("androidx.test:core:1.5.0")
    // 단위 테스트에서도 앱과 같은 org.json 구현을 쓴다
    testImplementation("org.json:json:20240303")
}

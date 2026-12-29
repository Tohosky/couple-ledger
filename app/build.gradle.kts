import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

val localProps = Properties().apply {
    val f = rootProject.file("local.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
val ksFile = localProps.getProperty("cl.keystore.file") ?: System.getenv("CL_KEYSTORE_FILE") ?: "../release.keystore"
val ksPass = localProps.getProperty("cl.keystore.pass") ?: System.getenv("CL_KEYSTORE_PASS") ?: ""
val kAlias = localProps.getProperty("cl.key.alias") ?: System.getenv("CL_KEY_ALIAS") ?: ""
val kPass = localProps.getProperty("cl.key.pass") ?: System.getenv("CL_KEY_PASS") ?: ""
val coupleNames = localProps.getProperty("cl.couple.names") ?: System.getenv("CL_COUPLE_NAMES") ?: "희찬,지혜"

android {
    namespace = "com.coupleledger.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.coupleledger.app"
        minSdk = 26
        targetSdk = 35
        versionCode = 32
        versionName = "3.7.2"

        buildConfigField("String", "SUPABASE_URL", "\"https://fjuwzceabljxpchbftdu.supabase.co\"")
        buildConfigField("String", "SUPABASE_KEY", "\"sb_publishable_AAu_2ZQwICzP1LWqn_ivag_2KxQAISD\"")
        buildConfigField("String", "COUPLE_NAMES", "\"$coupleNames\"")
        buildConfigField(
            "String",
            "RELEASE_NOTES",
            "\"• [미확인 알림 · 정기거래 버그 수정] 미확인 알림에서 수정하거나 '정기 거래' 등록 시 자동으로 확인 완료·고정지출 연결 처리되어 미확인 목록에서 즉시 사라지도록 개선\\n• [정기거래 중복 등록 방지] 이미 등록된 고정지출이면 중복 생성하지 않고 기존 항목에 연결 + 자동매칭 키워드 자동 저장\""
        )
    }

    signingConfigs {
        create("release") {
            storeFile = file(ksFile)
            storePassword = ksPass
            keyAlias = kAlias
            keyPassword = kPass
        }
    }

    buildTypes {
        release {
            signingConfig = signingConfigs.getByName("release")
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
        debug {
            isMinifyEnabled = false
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
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
}

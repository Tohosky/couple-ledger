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
        versionCode = 36
        versionName = "3.7.6"

        buildConfigField("String", "SUPABASE_URL", "\"https://fjuwzceabljxpchbftdu.supabase.co\"")
        buildConfigField("String", "SUPABASE_KEY", "\"sb_publishable_AAu_2ZQwICzP1LWqn_ivag_2KxQAISD\"")
        buildConfigField("String", "COUPLE_NAMES", "\"$coupleNames\"")
        buildConfigField(
            "String",
            "RELEASE_NOTES",
            "\"• [중복·예정 알림 차단 강화] 쇼핑몰 결제완료 카톡(주문번호/결제수단)·자동이체 예정안내·결제요청 차단 및 타앱 간 동일거래 중복 판정 10분 확장\\n• [주식 매수 병합 수정] * 마스킹 계좌번호 정확 매칭 + 계좌 변경 시 기존 보유종목 자동 재매칭 + 동일 계좌·티커 무조건 평단가중 합산 반영\""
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

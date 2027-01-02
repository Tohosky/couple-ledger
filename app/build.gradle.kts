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
        versionCode = 38
        versionName = "3.7.8"

        buildConfigField("String", "SUPABASE_URL", "\"https://fjuwzceabljxpchbftdu.supabase.co\"")
        buildConfigField("String", "SUPABASE_KEY", "\"sb_publishable_AAu_2ZQwICzP1LWqn_ivag_2KxQAISD\"")
        buildConfigField("String", "COUPLE_NAMES", "\"$coupleNames\"")
        buildConfigField(
            "String",
            "RELEASE_NOTES",
            "\"• [자유잔액 완료 고정지출만 반영] 홈 자유잔액·막대그래프에서 예정 미납 고정지출을 제외하고 실제 출금/완료분만 차감(미납 예정액 별도 안내)\\n• [연도 전환·데이터 보존] 웹 2027년 연금/IRP 수정 시 2026 납입액 덮어쓰기 방지, NULL 납입연도 오판 수정, 5,000건 페이지네이션\\n• [중복·오탐 방지] 투자 알림 더블탭 방지 및 매도 미선택·이종통화 보완, 페이결제 가맹점(현대/롯데/하나/삼성/우리) 오차단 수정, 원화 달러ETF 통화 오판 및 취소수수료 오판 수정\\n• [정합성·안정성 강화] 삭제 고정지출 거래 증발 방지, 연결 고정지출 체크 해제 안내, 용돈카드 수동완료 반영, 환불 막대 클램프, MoM 날짜·음수 비율 수정, 반복후보 1일 간격 제외, NaN/Infinity 방어, refreshData 레이스 및 업데이터 검증 강화\""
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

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
        versionCode = 39
        versionName = "3.7.9"

        buildConfigField("String", "SUPABASE_URL", "\"https://fjuwzceabljxpchbftdu.supabase.co\"")
        buildConfigField("String", "SUPABASE_KEY", "\"sb_publishable_AAu_2ZQwICzP1LWqn_ivag_2KxQAISD\"")
        buildConfigField("String", "COUPLE_NAMES", "\"$coupleNames\"")
        buildConfigField(
            "String",
            "RELEASE_NOTES",
            "\"• [오프라인 캐시 완전화] LocalCache에 스냅샷·배당·배당일정·투자알림·원본로그 5개 필드 저장 추가\\n• [알림·중복매칭 정밀화] InboxStyle(EXTRA_TEXT_LINES) 지원, 부부이름 정규식 이스케이프·소문자화, 짧은 키워드 반복후보 오탐 제거, Tier 2 별칭 규칙 이후 카테고리 규칙 계속 적용, AppUpdater 동시 다운로드 차단\\n• [UI·모달 안정성] 딥링크 미발견 시 해제+안내, 로그인 중복조회 제거, 고정지출 배지 공동항목 포함, 달력 환불 부호·색상 수정, 예산창 배경갱신 시 입력값 보존, 정기연결됨 버튼 비활성화, 보유종목 시장 전환 시 이전 가격 초기화\\n• [웹 추가 보완] refreshAll 응답 역전 방지, 타 월 거래 입력 시 고정지출 로그 재조회, 배우자 고정지출 필터·소유자 표기, 재연결 시 기존 고정로그 정리, 시세 갱신 개별 오류 격리, SW clients.claim 추가\""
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

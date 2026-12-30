# 우리집 자동 가계부 (Couple Ledger)

Android 네이티브 앱(`app/`)과 PC 웹 PWA(`index.html`)를 **단일 저장소**에서 함께 관리하는 부부·공동 자동 가계부입니다.  
카드·은행·지역화폐·증권사 알림을 자동으로 파싱해 **Supabase**에 실시간 동기화하고, 고정지출·달력·저축/투자 시뮬레이션까지 한 곳에서 관리할 수 있습니다.

> 기존 빌드·배포 요약 문서는 [BUILD_GUIDE.md](./BUILD_GUIDE.md)를 참고하세요.

---

## 주요 기능

### 1. 알림 자동 파싱 & 실시간 동기화 (`NotificationListenerService`)
- **카드·은행·페이·지역화폐 알림 자동 수집**: 국내 주요 카드사·은행·간편결제·지역화폐(인천e음 등) 및 문자·카카오톡 알림을 감지해 지출/입금/취소를 자동 분류합니다.
- **노이즈 필터링 & 중복 방지**: 이벤트·쿠폰·청구서·인증번호·광고 알림을 걸러내고, 간편결제와 카드사 중복 알림을 정제합니다.
- **내부 이체 판별**: `CL_COUPLE_NAMES` 환경변수/시크릿으로 설정한 본인·배우자 이름 목록을 기준으로 내부 이체를 구분합니다.
- **증권사 체결·분배금 알림 파싱**: 매수·매도·분배금 알림(종목명/티커, 수량, 단가, 통화, 금액)을 자동 인식합니다.
- **오프라인 로컬 캐시**: `LocalCache`로 네트워크가 불안정한 환경에서도 최신 상태를 유지합니다.

### 2. 4개 핵심 탭 & 수동 입력 (Android · Jetpack Compose)
- **홈**: 월별 수입·지출·예산 현황, 카테고리별 사용률 차트(`Charts.kt`), 목표 달성 진행률 요약
- **고정지출**: 정기 고정지출 항목 체크리스트 및 납부 관리
- **달력·내역**: 일자별 수입·지출 캘린더와 상세 거래 내역 조회·수정·삭제
- **저축·투자**: 저축 계좌 관리, 복리 시뮬레이터, 투자 전략/포트폴리오 모달(`PortfolioModals.kt`)
- **수동 입력(`+`)**: 현금 결제나 알림 미지원 거래를 직접 추가·편집

### 3. PC 웹 / PWA & 인앱 OTA 업데이트
- 루트 `index.html`, `manifest.json`, `sw.js` 기반 **GitHub Pages 호환 웹 앱(PWA)**을 함께 제공합니다.
- Android 앱의 `AppUpdater.kt`가 저장소의 `app-version.json`과 **SHA-256 해시**를 확인해 새 버전이 배포되면 앱 내에서 바로 업데이트를 안내합니다.
- `Pretendard` 폰트 및 `Material 3` 기반 깔끔한 모바일 UI를 제공합니다.

---

## 폴더 구조

```text
couple-ledger/
├── .github/workflows/release.yml   # Android 자동 빌드 · 서명 · Releases · OTA 갱신
├── app/
│   ├── build.gradle.kts            # 버전(versionCode/Name), RELEASE_NOTES, 서명 설정
│   └── src/main/java/com/coupleledger/app/
│       ├── MainActivity.kt         # 앱 진입점 및 4개 탭 네비게이션
│       ├── data/                   # SupabaseClient, LocalCache
│       ├── model/                  # 데이터 모델(Models.kt)
│       ├── parser/                 # NotificationParser (결제/취소/증권 알림 파싱)
│       ├── service/                # BankNotificationService (백그라운드 알림 리스너)
│       ├── ui/                     # Theme, Tabs, Charts, Modals, PortfolioModals
│       └── update/                 # AppUpdater (app-version.json 기반 OTA)
├── index.html                      # PC 웹 / PWA 단일 페이지 앱
├── manifest.json / sw.js           # PWA 매니페스트 및 서비스 워커
├── app-version.json                # 최신 Android APK OTA 메타데이터 (CI 자동 갱신)
├── icon.svg / icon-192.png / icon-512.png
├── local.properties.example        # 로컬 Android 빌드용 설정 템플릿
├── publish_release.ps1             # 수동 릴리스 보조 스크립트
└── BUILD_GUIDE.md                  # 간단 빌드·시크릿 안내
```

---

## 기술 스택

| 영역 | 기술 |
| --- | --- |
| Android 앱 | Kotlin, Jetpack Compose, Material 3, Gradle 8.11.1, JDK 17 (`minSdk 26`, `targetSdk 35`) |
| PC 웹 / PWA | HTML/CSS/JS (`index.html`), Service Worker (`sw.js`), Web App Manifest |
| 백엔드 / DB | Supabase (실시간 동기화 & REST API) |
| CI / 배포 | GitHub Actions (`release.yml`), GitHub Releases, GitHub Pages |

---

## 자동 빌드 & 배포 (GitHub Actions)

`app/**`, `build.gradle.kts`, `settings.gradle.kts`, `gradle.properties`, `.github/workflows/release.yml` 변경이 `main` 브랜치에 푸시되면 자동으로 다음 순서가 실행됩니다.

1. `app/build.gradle.kts`에서 `versionCode`, `versionName`, `RELEASE_NOTES` 추출
2. Secrets에 저장된 `release.keystore` 디코딩 및 서명된 Release APK 빌드
3. APK Artifact 업로드 (14일 보관)
4. GitHub Releases(`v<versionName>`) 생성 및 `couple-ledger-release.apk` 첨부
5. APK `SHA-256` 해시 계산 후 `app-version.json` 자동 커밋·갱신 (`[skip ci]`)
   - 이미 동일한 태그가 존재하는 경우 `force_republish`를 켜지 않으면 OTA 업로드는 건너뜁니다.

### 필요한 GitHub Actions Secrets

| Secret | 설명 |
| --- | --- |
| `KEYSTORE_BASE64` | 서명용 `release.keystore` 파일의 Base64 인코딩 문자열 |
| `CL_KEYSTORE_PASS` | 키스토어 비밀번호 |
| `CL_KEY_ALIAS` | 서명 키 별칭 |
| `CL_KEY_PASS` | 서명 키 비밀번호 |
| `CL_COUPLE_NAMES` | 내부 이체 판별용 구성원 이름 목록 (쉼표 구분) |

### 수동 재배포 / 강제 업데이트
GitHub **Actions → Build & Publish Android Release → Run workflow**에서 아래 옵션을 지정할 수 있습니다.
- `force_republish`: 이미 배포된 버전이어도 APK 및 `app-version.json`을 덮어쓰기
- `force_update`: `app-version.json`의 `force: true` 플래그 활성화

---

## 로컬 개발 & 빌드 (선택)

```powershell
git clone https://github.com/Tohosky/couple-ledger.git
cd couple-ledger
```

1. `local.properties.example`을 `local.properties`로 복사한 뒤 `sdk.dir`와 서명 정보(`cl.keystore.*`, `cl.couple.names`)를 입력합니다.
2. 프로젝트 루트에 `release.keystore`를 배치합니다.
3. 아래 명령으로 Release APK를 빌드합니다.

```powershell
gradle assembleRelease --no-daemon
```

> **PC 웹 수정**: 루트의 `index.html` 수정 후 `main`에 푸시하면 GitHub Pages에 자동 반영됩니다.

---

## 보안 주의사항

- `release.keystore`, `*.jks`, `local.properties`, `*.apk`는 `.gitignore`로 제외되어 있으며 **절대 저장소에 커밋하지 마세요**.
- 본 저장소는 공개(Public) 저장소이므로 개인 실명, 계좌번호, 인증 키 등은 코드·문서에 직접 적지 말고 GitHub Actions Secrets 또는 로컬 `local.properties`로 관리하세요.

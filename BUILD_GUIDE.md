# 우리집 자동 가계부 (Android + PC 웹 통합 저장소)

이 저장소(`Tohosky/couple-ledger`) **하나**에 Android 앱 소스(`app/`), PC 웹(`index.html`), OTA 버전 메타데이터(`app-version.json`), 서명된 APK Releases가 모두 통합되어 있습니다.

---

## 1. 어느 PC에서나 바로 업데이트 (초기 세팅 0단계)

JDK, Android SDK, 서명키(`release.keystore`), 실명 목록(`CL_COUPLE_NAMES`)이 **GitHub Actions Secrets**에 암호화 저장되어 있습니다.

```powershell
git clone https://github.com/Tohosky/couple-ledger.git
cd couple-ledger
```

- **Android 앱 업데이트**: 코드 수정 + `app/build.gradle.kts`의 **`versionCode` (+1)**, **`versionName`**, **`RELEASE_NOTES`** 수정 → `git push origin main`
  - **GitHub Actions**가 내장 `GITHUB_TOKEN`(만료 없음)으로 **빌드 → 서명 → SHA-256 계산 → Releases 업로드 → `app-version.json` 갱신**까지 자동 처리합니다.
- **PC 웹 업데이트**: 루트 `index.html` 수정 후 `git push origin main` → GitHub Pages 자동 반영!
- **수동 재배포/강제 업데이트**: **Actions → Build & Publish Android Release → Run workflow** (`force_republish` / `force_update`)

### 등록된 GitHub Actions Secrets
- `KEYSTORE_BASE64`: `release.keystore` 원본 (Base64)
- `CL_KEYSTORE_PASS`, `CL_KEY_ALIAS`, `CL_KEY_PASS`: 앱 서명 비밀번호·별칭
- `CL_COUPLE_NAMES`: 알림 내부이체 판별용 본인/배우자 이름 목록

---

## 2. (선택) 로컬 PC에서 직접 빌드할 때

1. `release.keystore`를 프로젝트 루트에 배치
2. `local.properties.example`을 `local.properties`로 복사해 `sdk.dir` 및 서명 비밀번호 입력
3. `gradle assembleRelease --no-daemon` 실행

## 보안 주의사항
- `release.keystore`, `*.jks`, `local.properties`, `*.apk`는 `.gitignore`로 차단되어 있으며 절대로 커밋하지 마세요.

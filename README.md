# 녹음업톡 (CallTalk)

통화 녹음을 **Google Drive에 자동 백업**하고, 전사본을 **카카오톡 같은 대화방**으로 읽고 검색하는 안드로이드 앱입니다.
자체 서버 없이 **내 Google Drive와 내 API 키**만으로 동작하며, MIT 라이선스로 공개되어 있습니다.

> 전화 통화 녹음이 쌓여도 찾기 어렵고, 백업·정리가 번거로웠다면 이 앱 하나로 해결해 보세요.

## 주요 기능

- **Google Drive 자동 백업 · 검증 후 정리**
  - 폰의 `Recordings` 폴더(또는 직접 고른 폴더)를 훑어 `통화녹음_백업/YYYY-MM/`에 원본 그대로 업로드
  - 업로드 후 Drive 파일 ID·크기·SHA-256을 검증하고, 고른 정책에 따라 폰의 원본을 정리
  - 정책: `서버에 백업 후 원본 삭제` / `백업 후 N일간 보관` / `지우지 않기 (백업만)`
  - Wi-Fi에서만 · 충전 중일 때만 · 배터리 하한 같은 자동 백업 조건 설정
  - 진행률은 상단 알림과 백업 현황 화면에서 확인 (앱을 닫아도 백그라운드로 진행)
- **카톡 스타일 대화방**
  - 전사문(`.txt`)을 말풍선·화자(나/상대)·시각으로 보여 주고, 말풍선을 누르면 그 시점부터 녹음을 재생
  - 말풍선을 길게 눌러 내용·화자 수정, 대화방 전체 화자 `나 ↔ 상대` 뒤집기
  - 상대별 프로필 사진과 대화방 배경화면(프리셋·갤러리 사진)
  - 최근 3개월 우선 로딩, 로컬 캐시, 스켈레톤 로딩, `New!` 새 녹음 배지, `전부 읽음`
- **AI 대화 정리 (내 키로 내가 고르는 엔진)**
  - 지원 엔진: **Gemini**(무료·화자 구분), **Groq**(무료·매우 빠름), **Deepgram**(무료 체험·화자 구분), **OpenAI ChatGPT**(유료)
  - 새 녹음 자동 전사, 한 줄 요약(`요약:`), 타임스탬프 대사(`[MM:SS] 나/상대: …`)
  - 가끔 AI 맥락 교정(확실한 오타만 조용히, 애매한 것은 `사용자 확인이 필요합니다` 알림)
  - **확인 필요 교정 제안** — 통화방 상단의 `교정 제안 N` 버튼으로 대기 중인 제안을 언제든 다시 열고, 항목마다 `▶ MM:SS 듣기`(제안 시각 2초 앞부터 약 10초 미리듣기 후 자동 정지) · `적용`(AI 추천 그대로) 또는 `직접 입력`으로 바꿉니다. 직접 입력한 단어는 `자주 쓰는 단어`에 바로 등록할지 물어봅니다. 시각 표기가 없는 짧은 구절 제안도 전사문 본문에서 해당 줄의 시각을 찾아 미리듣기 버튼을 보여 줍니다.
  - 키는 `EncryptedSharedPreferences`에 기기 안에만 암호화 저장
- **통화 약속 캘린더 연동** — 통화에서 개인 약속 한 건을 찾아 폰 캘린더에 등록해요.
  - 설정 → `캘린더 약속 연동`: `끄기`(기본) · `확인 후 등록` · `자동 등록`. 켤 때만 캘린더 권한을 요청해요.
  - `가게·손님 예약 통화 제외`(기본 켜짐), `대상 캘린더`, `미리 알림`(기본 30분 전)을 고를 수 있어요.
  - 날짜가 없거나 모호하거나 확신도가 낮으면 등록하지 않고, 확신도 보통·시간 미정인 약속은 자동 등록 대신 확인 알림으로 바꿔요.
  - 통화방 `브리핑` 탭의 `📅 제목 · 날짜 시간` 카드에서 `캘린더 등록` / `등록됨 · 보기` / `무시`를 고르고, 자동 등록 알림의 `삭제`로 바로 되돌릴 수 있어요.
- **내 AI에게 부탁하기** — AI 대화 정리 설정의 엔진 카드(Gemini·Deepgram·Groq·ChatGPT)마다 있는 버튼으로, API 키 발급을 평소 쓰는 AI 채팅에 부탁하는 요청문을 클립보드에 복사해 줍니다.
- **AI 대화 검색** — 자연어로 질문하면 관련 통화와 시점을 찾아 줍니다. `@이름 검색어` 형식으로 특정 상대의 통화 안에서만 검색할 수도 있습니다.
- **발신자 별칭 · AI 이름 추천** — 연락처에 없는 번호에 짧은 별칭을 붙이고, AI가 추천한 이름에는 `AI` 배지를 표시합니다. Drive의 `_별칭추천.json`을 하루 한 번 자동 반영합니다.
- **자주 쓰는 단어 알약 보드** — 자주 쓰는 고유명사를 등록해 두면 AI 전사·교정의 참고 힌트로 사용합니다.
- **6가지 테마** — 라이트 · 다크 · 민트 · 핑크 · 라벤더 · 버터
- **처음 실행 안내 (1~13단계 인터랙티브 튜토리얼)** — 실제 통화 대신 가상 예시 목록·대화방 화면에서 검색·새로고침·AI 이름 마크·말풍선 재생/수정·상단 도구·미니 플레이어를 1~8/13단계로 안내하고, 이어지는 9~13/13단계에서는 실제 설정 > 환경 설정 > AI 대화 정리 설정 화면에서 엔진 카드 5개(Gemini·Deepgram·ChatGPT·Groq·온디바이스)를 하나씩 밝혀 장단점을 설명합니다.
  - 보관 정책을 고른 직후, 배터리 최적화에서 녹음업톡을 예외로 두는 시스템 창을 한 번 띄웁니다. (허용하지 않아도 백업·대화 정리는 그대로 동작하며, 설정 → 배터리·알림 설정에서 다시 열 수 있습니다.)
- **무료 인앱 업데이트** — GitHub Releases의 최신 버전을 앱에서 바로 확인하고 설치합니다.
  - 설정 → **`업데이트 알림 받기`** 토글(기본 켜짐). 끄면 앱을 열 때 자동 팝업이 뜨지 않습니다.
  - 꺼 두어도 **`버전 1.0.2 · 업데이트 확인`** 에서 언제든 최신 버전과 릴리스 노트를 직접 확인할 수 있습니다.
- **문의하기 / 버그 제보** — 설정에서 GitHub Issues 페이지로 연결됩니다.
- **☕ 개발자 후원하기** — 설정에서 카카오페이 후원 링크로 연결됩니다.

## 다운로드 및 설치

1. GitHub Releases 페이지에서 최신 `CallTalk-vX.Y.Z.apk`를 다운로드합니다.
2. 휴대폰에서 APK를 열어 설치합니다. (출처를 알 수 없는 앱 설치 권한을 한 번 허용해야 할 수 있습니다.)
3. 이후 새 버전은 앱 안의 **업데이트 확인 → 다운로드 및 설치**로 이어서 설치할 수 있습니다.

## 최초 설정 가이드

### 1. Google Drive 연결 (OAuth Android 클라이언트 만들기)

앱은 자체 서버가 없고 **사용자 본인의 Google Cloud 프로젝트**로 Drive에 접근합니다.
아래 순서대로 본인용 Android OAuth 클라이언트를 하나 만들면 됩니다.

1. [Google Cloud Console](https://console.cloud.google.com/)에서 새 프로젝트를 만들고 [Google Drive API](https://console.cloud.google.com/apis/library/drive.googleapis.com)를 사용 설정합니다.
2. **Google Auth Platform(인증 플랫폼)** 에서 OAuth 동의 화면을 설정합니다.
   - External(외부) + 테스트 상태라면 **테스트 사용자**에 로그인할 본인 Google 계정을 추가하세요.
   - 데이터 액세스 범위에 `https://www.googleapis.com/auth/drive`를 추가하세요. (앱은 Drive의 통화녹음 백업 폴더를 읽고 쓰고 지우기 위해 이 범위를 씁니다.)
3. [클라이언트](https://console.cloud.google.com/auth/clients)에서 **Android** 유형의 OAuth 클라이언트를 만듭니다.
   - 패키지 이름: `kr.hyuni.callbackup`
   - SHA-1 인증서 지문: 아래 방법 중 하나로 본인이 설치하는 APK의 서명 지문을 확인해 넣습니다.

```sh
# 본인이 직접 빌드한 경우 (Android Studio 또는 명령줄)
./gradlew signingReport

# 또는 keystore 파일에서 직접 확인 (macOS/Linux)
keytool -list -v -keystore <keystore 파일> -alias <alias> | grep SHA1

# Windows
keytool -list -v -keystore <keystore 파일> -alias <alias> | findstr SHA1
```

> GitHub Releases에 올라가는 **공식 배포 APK의 서명 SHA-1**은 각 릴리스 노트에 적혀 있습니다.
> 직접 빌드한 APK를 쓴다면 그 APK를 서명한 키의 SHA-1을 등록하세요.

4. 앱을 열고 **Google Drive 연결**을 눌러 로그인·권한을 허용한 뒤 **Google Drive 연결 점검**으로 용량과 폴더를 확인합니다.

### 2. 폰에 남은 녹음 정리 정책 고르기

처음에는 **`지우지 않기 (백업만)`** 을 골라 테스트 폴더의 복사본 몇 개로 확인한 뒤, 원하는 정책으로 바꾸는 것을 권장합니다.
삭제할 때도 Drive 파일을 다시 조회하고 내용 해시를 비교해 검증이 끝난 파일만 정리하며, 실패·보류 파일은 지우지 않습니다.

### 3. AI 대화 정리 키 입력 (선택)

설정 → **AI 대화 정리 설정** 에서 엔진별 API 키를 넣고 사용할 엔진을 켜면 됩니다. 키가 없어도 백업·대화방·검색은 그대로 동작합니다.

| 엔진 | 특징 | 키 발급 |
| --- | --- | --- |
| Gemini | 무료 · 화자 구분 · 기본 추천 | https://aistudio.google.com/apikey |
| Groq | 무료 · 아주 빠름 · 화자 구분 없음 | https://console.groq.com/keys |
| Deepgram | 가입 시 무료 체험 · 화자 자동 구분 | https://console.deepgram.com/ |
| OpenAI (ChatGPT) | 유료 · OpenAI 키 필요 | https://platform.openai.com/api-keys |

키는 기기의 암호화 저장소(`EncryptedSharedPreferences`)에만 보관되며, 다른 곳으로 전송되지 않습니다.

### 4. 업데이트 알림 설정

설정 → **`업데이트 알림 받기`** (기본 켜짐)

- 켜짐: 앱을 열 때 15분에 한 번 GitHub Releases의 최신 버전을 확인해 새 버전이 있으면 알려 줍니다. 같은 버전에서 `나중에`를 누르면 1시간 동안 다시 띄우지 않습니다.
- 꺼짐: 자동 확인·팝업을 하지 않습니다. **`버전 1.0.2 · 업데이트 확인`** 을 누르면 언제든 최신 버전과 릴리스 노트를 확인하고 설치할 수 있습니다.

## 개인정보와 권한

- 이 앱은 **자체 서버를 운영하지 않습니다.** 녹음 파일과 전사문은 사용자의 Google Drive에만 저장됩니다.
- AI 대화 정리를 켠 경우에만, 사용자가 직접 입력한 API 키를 사용해 해당 AI 사업자(Google 등)로 녹음·전사문이 전송됩니다.
- 앱이 요청하는 권한과 이유:
  - `READ_MEDIA_AUDIO` / `READ_EXTERNAL_STORAGE` / `MANAGE_EXTERNAL_STORAGE` — 폰에 있는 통화 녹음을 찾아 백업·정리
  - `READ_CONTACTS`(선택) — 상대 프로필 사진과 이름 조회 (연락처 앱은 절대 수정하지 않음)
  - `INTERNET`, `ACCESS_NETWORK_STATE` — Drive·AI API·업데이트 확인
  - `POST_NOTIFICATIONS`, `FOREGROUND_SERVICE(_DATA_SYNC)` — 백그라운드 백업 진행 알림
  - `REQUEST_INSTALL_PACKAGES` — GitHub Releases에서 받은 APK 설치
  - `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` — 첫 실행 시 백그라운드 백업·대화 정리가 끊기지 않도록 배터리 최적화 제외를 한 번 요청
  - `SYSTEM_ALERT_WINDOW`(선택) — API 키 발급 페이지 위에 단계 안내 카드 표시
- 앱을 삭제하면 기기에 저장된 설정·키·로컬 캐시가 함께 지워지며, **Google Drive의 백업 파일은 그대로 남습니다.**

## 직접 빌드하기

요구사항: JDK 17, Android SDK Platform 35, Gradle 8.9(저장소에 포함된 wrapper), Android Gradle Plugin 8.7.3

```sh
./gradlew testDebugUnitTest assembleDebug
```

- 결과물: `app/build/outputs/apk/debug/app-debug.apk`
- 단위 테스트: `./gradlew testDebugUnitTest`

### 서명된 릴리스 APK 만들기

키 파일은 절대 저장소에 커밋하지 마세요. (`.gitignore`에 `*.keystore`, `*.jks`, `*.pem`, `keystore.properties`가 등록되어 있습니다.)

1. keystore 생성 예시:

```sh
keytool -genkeypair -v -keystore calltalk-release.keystore -alias calltalk \
  -keyalg RSA -keysize 2048 -validity 10000
```

2. 저장소 루트에 `keystore.properties` 파일을 두거나 환경변수를 넘깁니다.

```properties
storeFile=/absolute/path/calltalk-release.keystore
storePassword=...
keyAlias=calltalk
keyPassword=...
```

또는 환경변수: `CALLTALK_KEYSTORE`, `CALLTALK_STORE_PASSWORD`, `CALLTALK_KEY_ALIAS`, `CALLTALK_KEY_PASSWORD`

3. 빌드:

```sh
./gradlew assembleRelease
```

### GitHub Actions 자동 빌드·릴리스

`.github/workflows/build-apk.yml` 이 `main` 푸시와 `v*` 태그 푸시에서 단위 테스트와 APK 빌드를 실행합니다.

- 릴리스 서명 Secrets(선택, 설정하면 서명된 릴리스 APK 생성):
  - `KEYSTORE_BASE64` — keystore 파일을 base64로 인코딩한 값 (`base64 -w0 calltalk-release.keystore`)
  - `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`
- Secrets가 없으면 서명 없이 **디버그 APK**를 빌드해 워크플로가 그대로 성공합니다.
- `v1.0.0` 같은 태그를 푸시하면 그 버전 이름으로 **GitHub Release**를 만들고 APK와 `SHA256SUMS.txt`를 자동 게시합니다.
  (`GITHUB_TOKEN`만 사용하며 외부 서버·비밀값이 필요 없습니다.)
- 릴리스 노트에는 서명된 APK의 SHA-1 지문이 자동으로 기록됩니다.

### 버전 올리기

`app/build.gradle` 의 `versionCode`(정수, 매 릴리스마다 +1)와 `versionName`(예: `1.0.0`)을 함께 올린 뒤 `v1.0.0` 형식의 태그를 푸시하세요.
앱은 `tag_name`의 버전을 현재 `BuildConfig.VERSION_NAME`과 비교해 새 버전일 때만 업데이트를 제안합니다.

## 저장소 구조

```
app/src/main/java/kr/hyuni/callbackup/   앱 본체 (Java, Android SDK)
app/src/main/res/                        아이콘·리소스
app/src/test/java/kr/hyuni/callbackup/   단위 테스트 (JUnit4)
.github/workflows/build-apk.yml          테스트·빌드·GitHub Release 자동화
AGENTS.md                                AI 에이전트·작업자 공통 작업 규칙(ponytail 기반)
```

## 문의 · 버그 제보 · 후원

- **문의하기 / 버그 제보**: https://github.com/fhwmaks50-pixel/CallTalk/issues/new
- **☕ 개발자 후원하기**: https://qr.kakaopay.com/Ej9FN6or6 (카카오페이 송금 링크)

## 라이선스

MIT License — [LICENSE](LICENSE) 참고

# Kwanwoo APP

Android와 iOS에서 공통 Kotlin 코드와 Compose Multiplatform UI를 공유하는 KMP 프로젝트입니다.

기존 Spring 프로젝트의 `templates`, `static/css`, `static/js`를 기준으로 모바일 앱 UI를 구성했습니다. 로그인, 게시글 피드와 이미지 스와이프, 회원 검색, 게시글 작성, 채팅 목록/대화, 알림, 개인 설정, 프로필, 계좌 조회 화면을 Android와 iOS가 공유합니다.

기본 빌드는 `https://www.kwanwoo.site`의 Spring API에 연결됩니다. 이메일 및 Google/Naver 로그인, 자동 토큰 갱신, 게시글, 회원 검색, 게시글 작성, 계좌, 채팅, 알림, 프로필 데이터를 실서버에서 가져옵니다.

모바일 인증 토큰은 브라우저 `localStorage` 대신 운영체제의 보안 로컬 저장소에 보관합니다. Android에서는 암호화된 SharedPreferences, iOS에서는 Keychain을 사용하며 API 요청마다 Access Token을 Bearer 헤더에 넣습니다. Access Token 만료 시 Refresh Token을 한 번 회전하고 요청을 재시도합니다.

서버 프로젝트에는 다음 모바일 인증 API가 추가되어 있습니다.

- `POST /api/mobile/auth/login`
- `POST /api/mobile/auth/refresh`
- `POST /api/mobile/auth/logout`
- `GET /api/mobile/auth/me`
- `GET /api/mobile/auth/oauth/{google|naver}`
- `POST /api/mobile/auth/oauth/exchange`

Google/Naver OAuth 제공자는 기존 서버 콜백인 `/login/oauth2/code/{registrationId}`로 돌아옵니다. 앱에서 시작한 로그인인 경우 서버가 2분 동안 한 번만 사용할 수 있는 Redis 교환 코드를 생성하고 `kwanwooapp://oauth/callback`으로 앱을 다시 엽니다. JWT는 URL에 넣지 않고 앱이 교환 API를 호출할 때만 발급됩니다.

## 옥상 놀이터와 추천 영상

- 로그인 화면에서 **옥상 놀이터**를 선택하면 이메일이나 Google/Naver로 로그인한 뒤 바로 입장합니다. **취소**를 누르면 로그인 후 피드로 이동합니다.
- 서버가 `recommendedVideo`를 제공하면 하단에 **관리자의 추천**이 표시됩니다. 영상에서 뒤로 가면 해당 목록 페이지로 돌아갑니다. **다시 연결**을 누르면 선택한 영상을 다시 엽니다.
- 관리자는 **설정 → 관리자 페이지 → 관리 메뉴 → 관리자의 추천 영상 설정**에서 영상을 관리합니다. **회원 화면 보기**에서 돌아오면 기존 설정 페이지가 열립니다.

앱은 서버의 `/playground`와 `/recommendation?embedded=true`를 앱 내 웹뷰로 엽니다. 옷장 색상 편집과 영상 목록은 서버 배포에 따라 반영됩니다. 조회수는 서버가 제공하는 플레이어에서 재생을 시작할 때 집계합니다.

## 프로젝트 구성

- `shared`: Android/iOS 공통 UI와 비즈니스 로직
- `androidApp`: Android 애플리케이션 진입점
- `iosApp`: iOS Xcode 프로젝트와 SwiftUI 진입점

### 공통 코드 길잡이

공통 코드의 시작점은 [App.kt](shared/src/commonMain/kotlin/com/kwanwoo/app/App.kt)입니다. 아래 파일 경로는 이 파일이 있는 디렉터리를 기준으로 합니다.

| 변경할 동작 | 관련 파일 |
| --- | --- |
| 로그인, 계정 전환, 로그아웃 | `AppState.kt`에서 회원별 화면 상태를 관리하고 `AppEffects.kt`에서 조회와 외부 이벤트를 처리합니다. |
| 탭 이동, 상세 화면, 뒤로 가기 | `core/navigation/AppNavigation.kt`에 이동 규칙이 있습니다. `MainScreen.kt`, `FeatureContent.kt`, `AppOverlays.kt`에서 화면을 구성합니다. |
| 게시글 수정, 좋아요, 북마크 | `feature/board/BoardState.kt`에서 피드, 검색, 프로필, 상세 화면의 게시글을 함께 갱신합니다. |
| 채팅 | `feature/chat/ChatSession.kt`에서 연결과 전송을 관리하고 `feature/chat/ChatHistory.kt`에서 조회 결과와 실시간 이벤트를 합칩니다. |
| 메모 | `feature/memo/MemoEditor.kt`에서 입력을 받고 `feature/memo/MemoEditorState.kt`에서 임시 저장, 재시도, 버전 충돌을 처리합니다. |
| 서버 연동 | `data/KwanwooApi.kt`와 기능별 `*Api.kt`에 요청을 정의합니다. 인증 갱신과 세션 전환은 `core/session/ApiSession.kt`에서 처리합니다. |
| 공통 UI | `design`에 테마, 목록, 공통 폼과 대화상자를 모았습니다. |
| 기기 저장소 | `core/storage`에서 회원별 초안, 사진 파일, 공유 받은 항목을 처리합니다. |
| 서버 호환성 | `core/network/MobileFeature.kt`와 `MobileRead.kt`에서 서버 기능 키, JSON 조회와 구버전 대체 경로를 관리합니다. |

`feature` 아래에는 기능별 화면, 상태, API를 함께 둡니다. 공통 테스트는 `shared/src/commonTest`의 같은 패키지에 둡니다. Android와 iOS별 구현은 각각 `androidMain`, `iosMain`에 둡니다.

## 서버 환경 선택

| 환경 | Android Gradle 설정 | Xcode 빌드 설정 |
| --- | --- | --- |
| 운영 | 기본값 `production` | 기본값 `production` |
| 테스트 | `-PstudyEnvironment=test -PstudyHost=staging.example.test` | `STUDY_ENVIRONMENT=test STUDY_HOST=staging.example.test` |
| 개발 | `-PstudyEnvironment=development -PstudyHost=dev.example.test` | `STUDY_ENVIRONMENT=development STUDY_HOST=dev.example.test` |

예시 호스트를 실제 HTTPS 서버의 호스트명으로 바꿉니다. 프로토콜, 포트와 경로는 생략합니다. 셸에서 Gradle을 직접 실행할 때도 `STUDY_ENVIRONMENT`와 `STUDY_HOST`를 지정할 수 있으며 환경 변수가 Gradle 속성보다 우선합니다. 운영 호스트는 고정입니다. 환경과 호스트별로 로그인 토큰·작성 중인 글·채팅 사진·위젯·공유 항목을 분리하고, 운영 빌드는 기존 저장 위치를 유지합니다.

Android의 개발·테스트 앱 ID에는 `.development`, `.test`가 붙습니다. 별도 Firebase 앱을 연결할 때는 아래의 `studyFcm` 접두어를 각각 `studyDevelopmentFcm`, `studyTestFcm`으로 바꿉니다. iOS의 기본 번들 ID와 서명 설정은 동일합니다. 앱과 두 확장에 같은 Xcode 설정을 전달해야 합니다.

## 서버 배포와 호환성

서버를 먼저 배포합니다. 앱은 로그인과 `GET /api/mobile/auth/me`의 `features`를 확인합니다. 프로필 통계·옥상 접속자 수·게시글 검색은 지원되는 서버에서 JSON으로 조회하고, 구버전에서는 기존 웹 화면을 읽습니다. 로그인 기기와 푸시 설정, 메시지 저장 확인은 해당 기능이 제공될 때만 요청합니다.

관리자 채팅방 검색은 30건씩 표시하며, 구버전에서는 기존 전체 목록을 앱에서 검색합니다. 대화 검색은 응답의 `X-Has-Next`로 50건 이후의 결과를 이어서 불러옵니다. 사진은 회원과 방을 구분해 복구합니다. 전송 완료, 첨부 취소, 채팅방 나가기 또는 회원 탈퇴 시 해당 임시 파일을 정리합니다.

홈 피드와 프로필 사진 목록은 다음 페이지 요청에 숫자 `cursor`와 직전 응답의 `nextBefore`를 `before`로 함께 보냅니다. 구버전 서버에서 `nextBefore`를 생략하면 숫자만 보냅니다. 게시글 사진을 두 번 누르면 좋아요가 추가되며, 취소는 하트 버튼에서 할 수 있습니다. 좋아요 수와 팔로우 여부는 서버 응답을 우선합니다.

단체 채팅방을 만들면 응답의 `roomId`로 바로 입장합니다. 숫자만 돌려주는 구버전에서는 새로 확인된 같은 이름의 방이 하나일 때만 엽니다. 계좌 종류는 서버의 `accountTypeName`을 우선 표시하고, 표시명이 없으면 상품 코드에서 찾습니다.

피드·프로필 목록, 대화 내역, 읽지 않은 알림 수와 수신 통화 조회는 서버가 HTTP 429와 `Retry-After: 1`을 함께 보낼 때 같은 로그인에서 1초 후 한 번 재시도합니다. 이 처리는 조회 요청에만 적용됩니다.

서버에서 지원 기능을 변경할 때는 서버의 `docs/mobile.openapi.json`과 앱의 [모바일 API 명세](shared/src/androidHostTest/resources/mobile.openapi.json)를 함께 갱신합니다. Android 호스트 테스트는 기능 키와 주요 요청·응답 예시를 검증합니다. 두 프로젝트가 나란히 있으면 `../study/docs/mobile.openapi.json`과 앱의 명세가 같은지도 검사합니다.

## 일정, 보관함과 빠른 동작

- 프로필의 **일정과 보관함**은 로그인 세션을 공유하는 앱 내 웹 화면입니다. 월별 할 일과 반복 예정일, 일기, 투표로 확정한 약속을 한곳에 표시합니다. 저장한 게시글의 폴더, 메모 휴지통, 방해 금지, 버그 신고 결과도 여기에서 관리합니다.
- 채팅의 **방 관리 · 예약**에서 개인별 고정과 보관, 공지, 예약 발송과 취소, 옥상 초대, 투표 결과 확정을 사용할 수 있습니다. 보관한 방은 채팅 관리에서 다시 엽니다. 방해 금지 예외를 설정해도 방 자체의 음소거가 우선합니다.
- 프로필의 **내 작업실 → 옥상**에서 퀘스트 보상과 정원을 관리하고 시즌 순위를 봅니다. 실시간 관전은 옥상에 접속한 뒤 진행 중인 친구 대전을 엽니다. 상대가 아직 선택 중인 기술은 표시하지 않습니다.
- **내 기기 보관함**의 작성 중 탭에는 로그인한 회원의 글, 메모, 채팅 초안이 표시됩니다. 오프라인 탭에는 기기에서 최근에 읽은 자료를 최대 20개 보관합니다. 할 일은 필터별 최대 100개, 채팅은 방별 최근 50개 메시지의 텍스트를 저장합니다. 저장 시점 이후 변경 사항은 온라인에서 다시 열어 확인하세요. 저장본은 개별 삭제할 수 있고 로그아웃이나 계정 전환 시 비워집니다.
- **앱 잠금**에서 기기의 생체 인증으로 앱 전체, 메모, 계좌 또는 두 영역을 잠급니다. 메모 잠금은 초안과 메모를 볼 수 있는 보관함·작업실에도 적용됩니다. 기기 홈 화면의 앱 아이콘을 길게 누르면 글·메모·할 일 작성과 채팅 목록을 바로 열 수 있습니다.
- 지원 기기에서는 채팅 알림에 답장하거나 할 일을 완료하고 1시간 뒤 다시 알림 또는 내일로 마감일 변경을 선택할 수 있습니다. 이전 앱에는 일반 알림을 보냅니다.
- **앱·서버 호환성**에서는 서버 빌드와 기능 지원 여부를 확인합니다. 버그 신고에 운영체제와 앱 버전, 화면 이름, 최근 실패 요청 식별자를 첨부할지 미리 보고 선택할 수 있습니다.

서버의 `organizer`와 `memberStudio` 기능 키에 따라 해당 메뉴가 표시됩니다. 서버 이관 방법과 운영 설정은 서버 저장소의 `docs/mobile-features-and-recovery.md`에 있습니다.

## 화면과 메모 복구

시스템이 화면을 다시 만들 때 같은 서버와 회원인지 확인한 뒤 이전 탭, 게시글·댓글 또는 채팅방을 복원합니다. 화면 위치에는 식별자와 표시 상태만 남깁니다. 채팅방은 참여 여부를 다시 확인하며, 푸시나 위젯으로 앱을 열면 해당 이동을 우선합니다. 게시글·채팅방·계좌 알림은 연결된 항목을 확인하고 화면을 연 뒤 읽음 처리합니다.

메모는 입력이 0.3초간 멈추거나 편집기가 닫힐 때, 앱이 백그라운드로 갈 때, 저장 요청을 보낼 때 기기에 초안을 남깁니다. 초안과 저장 재시도 정보는 서버와 회원별로 구분합니다. **개인 메모**에서 **기기 초안**을 선택해 이어 쓰거나 삭제할 수 있습니다. 서버 원본이 변경됐거나 확인되지 않으면 새 메모로 복구할 수 있습니다. 저장이 확인되면 해당 초안을 지웁니다.

**메모 → 변경 기록 비교 · 복구**에서 서버 저장본이나 이전 기록을 선택하면 작성 중인 내용과 각각 스크롤해 볼 수 있습니다. 어느 쪽을 선택해도 별도 메모로 저장하며 원본과 입력 내용은 유지합니다. **오늘 이어서 하기**에서 연 할 일은 변경을 저장하거나 **목록으로**를 누르면 전체 목록으로 돌아갑니다.

## Android 실행

1. Android Studio에서 프로젝트 루트 폴더를 엽니다.
2. Gradle Sync를 실행합니다.
3. `androidApp` 실행 구성을 선택하고 에뮬레이터 또는 기기에서 실행합니다.

명령행 빌드:

```shell
./gradlew :androidApp:assembleDebug
```

## iOS 실행

1. Xcode를 설치하고 활성 개발자 디렉터리로 선택합니다.
2. `iosApp/iosApp.xcodeproj`를 Xcode에서 엽니다.
3. Team과 Signing 설정을 지정한 뒤 시뮬레이터에서 실행합니다.

현재 개발 환경에서 iOS를 빌드하려면 전체 Xcode 설치가 필요합니다.

## 테스트

`.github/workflows/verify.yml`에서 푸시와 풀 리퀘스트마다 Android 호스트 테스트·Lint·디버그 빌드와 테스트 환경 빌드를 검사합니다. iOS는 기기용 코드를 컴파일하고 시뮬레이터에서 공통 테스트를 실행한 뒤 앱과 확장을 빌드합니다. CI에는 배포용 서명이나 푸시 서비스 키가 필요하지 않습니다.

```shell
./gradlew :shared:allTests
```

`allTests`로 iOS 테스트까지 실행하려면 Xcode와 iOS 시뮬레이터 런타임이 필요합니다. 에뮬레이터 없이 공통 테스트를 실행하고 Android 앱을 빌드하려면 다음 명령을 사용합니다.

```shell
./gradlew :shared:testAndroidHostTest :androidApp:assembleDebug
```

기본 패키지는 `com.kwanwoo.app`이며 Android application ID와 iOS bundle ID도 동일하게 설정되어 있습니다.

## 모바일 원격 알림 설정

앱 설정의 **채팅·할 일 푸시 알림 허용**에서 기기 알림을 등록합니다. 알림을 누르면 로그인한 회원의 해당 채팅방이나 할 일 화면이 열립니다.

- Android는 Firebase에 `com.kwanwoo.app` 앱을 등록하고 빌드 시 `studyFcmAppId`, `studyFcmApiKey`, `studyFcmSenderId`, `studyFcmProjectId` Gradle 속성을 설정합니다.
- iOS는 Xcode의 실제 번들 ID에 Push Notifications 기능과 해당 권한을 포함한 프로비저닝 프로파일을 적용합니다. Debug는 APNs 개발 환경, Release는 운영 환경에 맞춥니다.
- 서버는 Android에 `PUSH_FCM_PROJECT_ID`와 서비스 계정 JSON 경로 `PUSH_FCM_CREDENTIALS_FILE`을 사용합니다. iOS에는 서버에서만 읽을 수 있는 `.p8` 경로 `PUSH_APNS_KEY_FILE`과 `PUSH_APNS_KEY_ID`, `PUSH_APNS_TEAM_ID`, `PUSH_APNS_TOPIC`을 설정합니다. 개발 기기에 보내려면 `PUSH_APNS_SANDBOX=true`를 사용합니다.

### 시스템 공유와 할 일 위젯

Android 공유 메뉴에서 사진을 선택하면 게시글 작성 화면에 첨부되고, 브라우저에서 공유한 링크는 메모 편집기로 열립니다. iOS에서는 공유 확장의 **초안 저장**을 누른 다음 앱을 열어 이어서 작성합니다. 로그인 전 받은 항목도 로그인 후 열 수 있습니다.

오늘 할 일 위젯은 오늘 마감과 기한이 지난 항목을 나눠 보여 줍니다. 각 영역을 누르면 앱에서 해당 필터가 열립니다. 마지막 갱신 시각을 표시하며, 로그아웃 시 기기에 저장한 위젯 내용을 지웁니다.

iOS 기기에 서명할 때는 앱, `ShareExtension`, `TodoWidget` 세 타깃에서 같은 App Group을 사용합니다. 기본값은 `group.com.kwanwoo.app`이며, 번들 ID를 변경한 경우 `Configuration/Config.xcconfig`의 `APP_GROUP_ID`와 각 타깃의 프로비저닝 프로파일을 맞춰 주세요. 두 확장의 기본 번들 ID는 `com.kwanwoo.app.share`와 `com.kwanwoo.app.todos`입니다.

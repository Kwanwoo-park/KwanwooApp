# Kwanwoo APP

Android와 iOS에서 공통 Kotlin 코드와 Compose Multiplatform UI를 공유하는 KMP 프로젝트입니다.

기존 Spring 프로젝트의 `templates`, `static/css`, `static/js`를 기준으로 모바일 앱 UI를 구성했습니다. 로그인, 게시글 피드와 이미지 스와이프, 회원 검색, 게시글 작성, 채팅 목록/대화, 알림, 개인 설정, 프로필, 계좌 조회 화면을 Android와 iOS가 공유합니다.

앱은 `https://www.kwanwoo.site`의 Spring API에 연결됩니다. 이메일 및 Google/Naver 로그인, 자동 토큰 갱신, 게시글, 회원 검색, 게시글 작성, 계좌, 채팅, 알림, 프로필 데이터를 실서버에서 가져옵니다.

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
| 탭 이동, 상세 화면, 뒤로 가기 | `AppNavigation.kt`에 이동 규칙이 있습니다. `MainScreen.kt`, `FeatureContent.kt`, `AppOverlays.kt`에서 화면을 구성합니다. |
| 게시글 수정, 좋아요, 북마크 | `BoardState.kt`에서 피드, 검색, 프로필, 상세 화면의 게시글을 함께 갱신합니다. |
| 채팅 | `ui/ChatSession.kt`에서 연결과 전송을 관리하고 `ui/ChatHistory.kt`에서 조회 결과와 실시간 이벤트를 합칩니다. |
| 메모 | `ui/MemoEditor.kt`에서 입력을 받고 `ui/MemoEditorState.kt`에서 임시 저장, 재시도, 버전 충돌을 처리합니다. |
| 서버 연동 | `data/KwanwooApi.kt`와 기능별 `*Api.kt`에 요청을 정의합니다. 인증 갱신과 세션 전환은 `data/ApiSession.kt`에서 처리합니다. |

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

```shell
./gradlew :shared:allTests
```

`allTests`는 iOS 테스트 실행 파일도 링크하므로 전체 Xcode 설치가 필요합니다. 에뮬레이터 없이 공통 테스트를 실행하고 Android 앱을 빌드하려면 다음 명령을 사용합니다.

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

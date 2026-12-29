# Kwanwoo APP for Windows

Windows 10/11 x64에서 실행하는 데스크톱 앱입니다. Android 및 iOS 앱과 같은 서버와 공통 화면을 사용합니다. 기본 설정은 운영 서버이므로 로그인 후 보낸 메시지와 게시물은 실제 계정에 반영됩니다. 로그인 화면의 **가입 없이 체험**에서는 예시 데이터를 사용합니다.

## 실행과 설치

소스에서 실행하려면 64비트 JDK 17을 설치하고 프로젝트 루트의 [run-windows.cmd](../run-windows.cmd)를 더블클릭하세요. 앱을 사용하는 동안 Gradle 콘솔을 열어 두세요. 첫 빌드에는 인터넷 연결이 필요합니다. PowerShell에서도 같은 작업을 실행할 수 있습니다.

```powershell
.\gradlew.bat :windowsApp:run
```

런타임을 포함한 배포본은 Windows에서 빌드합니다. 설치할 때는 EXE 또는 MSI 중 하나만 선택합니다.

| Gradle 작업 | `windowsApp/build/compose/binaries/main/` 아래 결과물 |
| --- | --- |
| `:windowsApp:createDistributable` | `app/KwanwooApp/KwanwooApp.exe`와 런타임이 들어 있는 폴더 전체 |
| `:windowsApp:packageExe` | `exe/KwanwooApp-1.0.0.exe` |
| `:windowsApp:packageMsi` | `msi/KwanwooApp-1.0.0.msi` |

```powershell
.\gradlew.bat :windowsApp:packageExe :windowsApp:packageMsi
```

### Windows에서 앱이 차단될 때

기본 빌드는 서명되지 않아 [Smart App Control](https://support.microsoft.com/en-us/windows/security/threat-malware-protection/smart-app-control-frequently-asked-questions)이 실행 파일이나 설치 파일을 차단할 수 있습니다. 이 기능은 개별 앱 예외를 지원하지 않습니다. 개발 중에는 위의 Gradle 작업으로 소스에서 앱을 실행할 수 있습니다. `run-windows.cmd`는 프로젝트와 JDK가 필요한 개발용 파일입니다.

배포 시에는 [Microsoft의 앱 서명 지침](https://learn.microsoft.com/en-us/windows/security/application-security/application-control/smart-app-control)에 따라 신뢰할 수 있는 코드 서명 인증서를 사용하세요. 설치 패키지를 만들기 전에 내부 실행 파일과 네이티브 라이브러리의 서명을 확인하고, 완성된 설치 파일도 서명해야 합니다.

## 사용법

- 비밀번호 입력란에서 Enter를 누르면 로그인합니다. Google·네이버 로그인은 기본 브라우저에서 진행합니다. 브라우저가 앱을 열도록 허용하면 원래 창에서 로그인이 완료됩니다.
- 창이 넓으면 왼쪽 메뉴가 표시됩니다. 채팅 메뉴에서 기존 방을 선택하거나 회원 검색을 통해 새 대화를 시작합니다. 창이 좁으면 목록과 대화를 한 화면씩 표시합니다.
- 채팅에서 Enter는 전송, Shift+Enter는 줄 바꿈입니다. Esc 또는 Alt+←로 이전 화면으로 이동합니다. 초대 링크는 클립보드에 복사됩니다.
- 사진 첨부, 채팅 파일 전송과 내려받기는 Windows 파일 대화상자를 사용합니다. 파일은 내려받기가 끝난 뒤 선택한 위치에 저장합니다.
- 통화에 사용할 마이크나 카메라가 없으면 **듣기만**으로 참여할 수 있습니다. 내 음성과 영상을 보내려면 Windows의 데스크톱 앱 접근 권한을 확인하세요. 영상 통화에서 **화면 공유**를 선택하면 선택한 모니터 전체가 상대에게 보입니다.
- 앱이 실행 중일 때 읽지 않은 채팅 수를 제목 표시줄에 표시합니다. 앱 종료 후 모바일 푸시 수신, 모바일 생체 인증 잠금과 홈 화면 위젯은 지원하지 않습니다.

## 로그인과 데이터

Windows는 `%LOCALAPPDATA%\KwanwooApp` 아래에 데이터를 저장합니다. 토큰, 오프라인 보관함, 전송 대기 메시지, 텍스트 초안과 거래 재시도 정보는 현재 Windows 사용자의 [DPAPI](https://learn.microsoft.com/windows/win32/api/dpapi/nf-dpapi-cryptprotectdata)로 암호화합니다. 사진 초안과 첨부용 임시 사진은 별도 파일로 저장합니다. 로그아웃하면 토큰과 오프라인 보관함이 지워집니다.

소셜 로그인 중에만 현재 사용자 레지스트리에 `kwanwooapp://oauth/callback` 처리기를 등록합니다. 요청이 끝나거나 5분이 지나면 등록을 해제합니다. 브라우저가 시작한 프로세스는 일회용 교환 코드를 원래 앱에 전달합니다.

Windows 요청은 `X-Chat-Platform: WINDOWS`를 사용합니다. 기기 관리, 통화 기록, 파일 전송과 동기화는 서버의 지원 기능에 따라 달라집니다. 별도 서버를 사용하려면 [서버 환경 선택](../README.md#서버-환경-선택)을 참고하세요.

## 검증

```powershell
.\gradlew.bat :shared:jvmTest :windowsApp:test
```

Windows 테스트는 임시 저장소와 테스트용 레지스트리 키를 사용합니다. [WebRTC](https://github.com/devopvoid/webrtc-java) 연결 테스트에서는 실제 마이크와 외부 서버 없이 두 참여자를 연결합니다. 화면 테스트는 빈 프로필에서 로그인 화면과 비회원 체험을 확인합니다. 로그인 화면 캡처는 `windowsApp/build/reports/windows/login.png`에 저장됩니다.

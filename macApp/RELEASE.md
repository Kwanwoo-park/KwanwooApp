# Kwanwoo Chat 0.21 배포와 검증

## 로컬 앱

macOS 14 이상이 필요합니다. macApp에서 실행합니다.

~~~sh
swift test
./build-app.sh
./package-app.sh local
shasum -a 256 -c build/Kwanwoo-Chat-0.21.0-$(uname -m)-local.zip.sha256
~~~

build/Kwanwoo Chat.app과 현재 아키텍처용 ZIP이 생성됩니다. 로컬 빌드는 임시 서명을 쓰므로 Mac에서 실행 중인 앱의 로컬 알림만 지원합니다. WebRTC 및 아이콘은 앱 안에 들어갑니다. 테스트용 프리뷰를 확인하려면 존재하는 폴더의 절대 경로를 KW_PREVIEW_DIR로 지정하고 swift test --filter desktopViewsFitAndRenderWithoutCredentials를 실행합니다.

## 서버와 함께 배포할 변경

1. study 서버의 AudioCallFacade, AudioCallSignalingService, RedisAudioCallStateStore 및 관련 DTO를 함께 배포합니다. 기존 통화가 없을 때 서버 인스턴스를 같은 버전으로 교체합니다. 이 버전을 배포하기 전에는 통화 소켓 복구를 보장할 수 없습니다.
2. 맥은 발신 또는 수락할 때 통화별 복구 키를 만듭니다. 서버는 다이제스트만 통화 상태에 보관합니다. 연결 수립 후 통화용 소켓이 끊기면 맥은 최대 8초간 RESUME을 시도합니다. 서버는 복구를 지원하는 참여자의 퇴장을 10초 유예합니다. 기존 세션의 늦은 종료가 새 소켓을 끊지 않는지 확인합니다. 명시적인 종료와 기존 웹·모바일의 연결 해제는 즉시 처리합니다. 통화 신호와 토큰은 로그에 기록하지 않습니다.
3. 종료 상태의 알림에는 서버의 MACOS 기기 등록과 PushDelivery, MobilePushTransport 변경도 필요합니다. 기존 push_device.platform은 VARCHAR(8)입니다. 기존 APNs용 push.apns.team-id, push.apns.key-id, push.apns.key-file 설정을 사용하고 push.apns.mac-topic에 com.kwanwoo.app.macchat을 지정합니다. push.apns.mac-sandbox 기본값은 false입니다. iOS의 topic은 별도로 유지합니다. 서버 외부 비밀 저장소에서 키를 주입하고 앱 번들에는 포함하지 않습니다.
4. Google과 네이버 로그인은 기존 /api/mobile/auth/oauth/{provider} 및 /exchange를 사용합니다. OAuth 콜백은 인증 창에서 kwanwooapp://oauth/callback으로 전달됩니다. REST 요청에는 일회용 코드만 넣습니다.
5. 서로 다른 네트워크에서 직접 연결할 수 없는 경우 /api/chat/audio/ice-servers가 반환하는 TURN 서버와 단기 인증 정보가 유효해야 합니다.

## Developer ID 배포

- 키체인에 Developer ID Application 서명 인증서와 개인 키가 필요합니다. DEVELOPER_ID_APPLICATION에는 서명 ID를 설정합니다.
- 원격 알림을 사용할 때는 Push Notifications가 허용된 macOS Developer ID 배포 프로파일의 로컬 경로를 MAC_PUSH_PROFILE에 지정합니다. 프로파일은 앱 식별자 및 production APNs 권한과 일치해야 합니다. 이 변수를 생략하면 푸시 권한이 빠진 앱이 생성됩니다.
- 공증할 때는 notarytool에 저장한 키체인 프로파일 이름을 NOTARY_PROFILE에 설정합니다. 인증서와 프로파일, 키 파일 및 환경 설정은 저장소 밖에서 관리합니다.

로컬 빌드가 완료된 뒤 ./package-app.sh signed를 실행하면 프레임워크와 앱에 Hardened Runtime 서명을 적용한 ZIP이 생성됩니다. ./package-app.sh notarize는 새로 서명한 ZIP을 Apple에 제출하고 응답을 기다린 뒤 티켓 부착과 Gatekeeper 검사까지 완료해야 ZIP을 출력합니다. 이는 외부 제출을 포함하는 별도 명령입니다.

## 실기기 확인 항목

- 테스트 계정 2개로 Mac과 iOS, Android, 웹 간 발신·수신·거절·음성·영상을 확인합니다. 같은 네트워크와 Wi-Fi·이동통신 조합에서 각각 수행합니다. 로컬 UDP 연결이 허용된 환경에서는 RTC_LOOPBACK=1 swift test --filter nativeVideoLoopback으로 합성 영상도 확인합니다.
- 세 명 중 두 명이 연결된 뒤 한 명이 나갑니다. 남은 Mac의 마이크와 공유가 즉시 꺼지고, 마지막 초대 만료 후 통화가 끝나 새 통화를 걸 수 있어야 합니다. 세 번째 사용자가 만료 전에 수락하면 수동으로 마이크와 영상을 켤 수 있어야 합니다.
- 통화 중 네트워크를 잠시 전환하고 기존 연결로 복구되는지, 복구가 안 되면 종료 및 다시 걸기가 되는지 확인합니다. 화면 잠금·사용자 전환·잠자기·로그아웃·창 닫기 후 카메라와 화면 공유 상태를 확인합니다.
- 내장 장치, USB, Bluetooth에서 마이크와 스피커를 바꾸고 카메라를 분리합니다. 창과 전체 화면 공유를 각각 시험하고 시스템 소리 선택 여부, 음소거 독립 동작, 앱 자체 소리 제외, 공유 중단 후 전송 정지를 확인합니다.
- 서명된 앱으로 알림 권한, 자동 로그인, 종료 후 푸시를 켜고 앱 종료 후 채팅과 전화를 보냅니다. 오래된 알림, 다른 기기에서 수락한 전화, 방별 음소거, 방해금지 및 로그아웃 후 알림이 잘못 연결되지 않는지 확인합니다.
- Google·네이버 로그인 성공, 취소, 자동 로그인 복구와 개인 할 일 수정·삭제·반복을 확인합니다. 실제 배포 기기에서 다운로드한 ZIP의 서명과 공증도 확인합니다.

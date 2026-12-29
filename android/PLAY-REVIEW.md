# Google Play 등록 준비

패키지 이름은 `dev.spotmusic.companion`입니다. GitHub에서 내려받은 APK가 ‘기기 보호를 위해 앱 차단됨’으로 표시되는 것은 인터넷에서 받은 앱의 알림 접근 등 민감 권한을 검사하는 Play Protect 설치 제한에 해당합니다. 새 배포 경로에서는 Play Console에 앱 번들을 업로드해 검토받습니다. [Google Play Protect 개발자 안내](https://developers.google.com/android/play-protect/warning-dev-guidance)

## Play Console에 제출할 내용

- 기능 설명은 ‘사용자가 선택한 Minecraft 서버에 현재 재생 곡과 재생 위치를 보냅니다’입니다. 알림 접근 권한은 사용자가 동의한 뒤 Android의 활성 미디어 세션을 조회하는 데만 사용합니다. 알림 본문이나 메시지는 읽지 않습니다.
- 포그라운드 서비스는 사용자가 도우미에서 시작한 음악 정보 동기화에 사용합니다. 앱 화면과 진행 알림에 연결 끊기 버튼이 있고, 연결을 종료하면 동기화 서비스가 중지됩니다. 서비스 유형은 `dataSync`입니다.
- 개인 키는 사용자가 입력하며 Android Keystore로 보호됩니다. 개인 모드에서 키와 가사 요청은 사용자가 선택한 AI 제공자에 보내고, 서버에는 번역 결과만 전달됩니다. 음악 정보는 사용자가 연결한 Minecraft 서버에 전달됩니다.
- 공개 개인정보 처리방침 URL은 [SpotMusic Android 개인정보 처리방침](https://github.com/KRsan0412/SpotMusic/blob/main/android/PRIVACY.md)입니다. Play Console의 검토용 접근 안내에는 테스트 서버의 Minecraft 계정으로 닉네임을 저장하고, `/lyrics link`로 서버를 등록하는 절차를 적습니다. 실제 사용자 키와 연결 코드는 제공하지 않습니다.

## 테스트 및 서명

개발자 계정에서 Play App Signing을 설정하고 서명된 AAB를 **내부 테스트**에 업로드합니다. Play가 서명해 배포하는 앱으로 설치와 알림 접근, 음악 재생 감지, Minecraft 연결을 검증합니다. 공개 출시는 계정 상태에 따라 별도의 테스트와 검토가 필요합니다. [Play 내부 테스트](https://support.google.com/googleplay/android-developer/answer/9845334) · [Play App Signing](https://support.google.com/googleplay/android-developer/answer/9842756)

기존 GitHub APK 위에 업데이트하려면 기존 앱 서명 키와의 호환성을 먼저 확인하세요. Play 서명 키가 기존 APK 서명 키와 다르면 앱 업데이트 및 기기 내 설정 유지에 영향을 줍니다. 업로드 키와 앱 서명 키의 등록은 Play Console에서 운영자 계정으로 진행합니다.

GitHub APK를 계속 배포한다면, 해당 APK가 잘못 차단되었다고 판단할 때 개발자 계정으로 Play Protect 검토를 요청할 수 있습니다. 이때 앱 버전, 다운로드 URL, 차단 문구, 패키지 이름과 APK의 서명 지문을 준비합니다. [Play Protect 검토 요청](https://developers.google.com/android/play-protect/warning-dev-guidance#appeal-play-protect-warning-status)

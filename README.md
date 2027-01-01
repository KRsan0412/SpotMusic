# SpotMusic

[![Windows 도우미 다운로드](https://img.shields.io/badge/Windows-도우미%20다운로드-0078D4?logo=windows)](https://github.com/KRsan0412/SpotMusic/releases/download/windows-helper/SpotMusicWindows.exe)
[![Android 도우미 다운로드](https://img.shields.io/badge/Android-도우미%20다운로드-296B46?logo=android)](https://github.com/KRsan0412/SpotMusic/releases/download/android-helper/SpotMusicAndroid.apk)

Paper 26.4.1용 가사 표시 플러그인입니다. 현재 곡명은 닉네임 위에 `가수 - 곡 이름`으로 표시됩니다. 각 플레이어는 캐릭터 주변에 교대로 나타나는 가사와 다음 줄을 볼 수 있습니다. 가사와 곡명을 그리는 `TextDisplay`에는 히트박스가 없어 플레이어와 투사체가 그대로 통과합니다.

이 프로젝트는 개발 과정에서 AI를 활용해 제작했습니다.

## 설치

1. [릴리즈](https://github.com/KRsan0412/SpotMusic/releases/latest)에서 SpotMusic JAR를 다운로드해 Java 25로 실행하는 Paper 서버의 `plugins` 폴더에 넣고 서버를 시작합니다. 업데이트할 때는 이전 SpotMusic JAR를 교체합니다.
2. 게임에서 `/lyrics demo`로 내장 데모를 재생합니다. `/lyrics`에서 표시 위치와 크기를 조절할 수 있습니다.
3. Minecraft 서버 링크에 **웹사이트(Website)** 주소가 있으면 LRCLIB 조회에 자동으로 사용됩니다. 웹사이트가 없으면 OP 계정으로 `/lyrics contact <운영자 이메일 또는 프로젝트 웹사이트 주소>`를 한 번 실행하세요. 서버 콘솔에서는 `/`를 빼고 입력합니다. 값은 `plugins/SpotMusic/config.yml`에 저장되고 가사 조회에 즉시 적용됩니다.

처음 설치한 서버에서는 권한이 있는 관리자에게 **[SpotMusic 시작 가이드]**를 한 번 안내합니다. 채팅에서 클릭하거나 `/lyrics first`를 입력하면 Tailscale 다운로드 링크, 서버용 명령 및 설정 복사 버튼, Windows 도우미 연결 순서가 표시됩니다. 기존 서버에서도 `/lyrics first`로 가이드를 열 수 있습니다. 콘솔 명령은 `lyrics first`입니다.

게임이나 서버 콘솔에서 `/lyrics version`으로 SpotMusic과 ivLyrics 애드온의 설치 버전과 업데이트 여부를 확인합니다. 서버 콘솔에서는 앞의 `/`를 빼고 입력하세요. 애드온은 [공개된 최신 버전 번호](ivlyrics-version.json)로 비교하며 다운로드에는 비공개 저장소 접근 권한이 필요합니다. 조회 결과는 10분간 재사용합니다. Windows 도우미는 연결한 서버에서 애드온이 활성화된 경우에만 ivLyrics 공유와 오프셋 설정을 표시합니다.

관리자는 `/lyrics reload`로 `config.yml`, `preferences.yml`, `ai-keys.yml`을 다시 읽어 적용할 수 있습니다. 콘솔에서는 `lyrics reload`를 입력합니다. 브리지 포트를 바꾸거나 브리지를 끄면 기존 Windows 연결이 종료됩니다. 로컬 가사 파일을 수정했다면 다음 `/lyrics local`에서 새 내용을 읽습니다.

`/lyrics contact`는 현재 설정 상태를 확인합니다. `/lyrics contact auto`는 직접 설정한 값을 지우고 서버 웹사이트 자동 감지로 돌아갑니다. LRCLIB는 요청을 식별하기 위해 앱 이름·버전과 웹사이트 주소 또는 이메일을 요구합니다. 일반 조회에는 API 키가 필요 없습니다. [LRCLIB API 문서](https://lrclib.net/docs)

## Windows 및 Android 자동 싱크

1. 음악을 듣는 기기에서 Windows 10(1809 이상)·11 또는 Android 8 이상용 도우미를 엽니다.
2. 도우미에 Minecraft 닉네임을 입력하고 **닉네임 저장**을 누릅니다. Minecraft에서는 `/lyrics link`를 실행합니다. 채팅에 나온 `주소|코드`를 3분 안에 도우미에 붙여 넣거나 직접 입력한 뒤 **서버 등록**을 누릅니다.
3. 등록한 서버를 목록에서 선택하고 **연결**을 누릅니다. 같은 휴대전화로 Minecraft를 플레이한다면 도우미에서 연결을 누른 뒤 최대 3분 안에 게임 서버에 접속해도 됩니다. 서버와 앱을 다시 시작해도 등록 정보는 유지됩니다.
4. 앱의 **연결 끊기** 또는 Minecraft의 `/lyrics unlink`로 연결을 종료합니다. **목록에서 삭제**는 해당 기기의 등록 정보를 지웁니다. Minecraft에서 `/lyrics revoke`를 실행하면 해당 서버의 모든 도우미 등록을 폐기할 수 있습니다.

서버가 여러 개라면 각 서버에서 한 번씩 등록합니다. 연결할 때는 저장한 닉네임으로 해당 서버에 접속해야 합니다. 최초 등록에서 확인한 Minecraft UUID에 등록 키가 묶이며, 키는 Windows 계정 또는 Android Keystore로 암호화해 기기에 보관합니다.

앱의 **음악 앱 필터**를 비워 두면 현재 활성 미디어 세션을 자동으로 감지합니다. 특정 앱을 고르려면 앱 이름이나 패키지 이름의 일부를 입력합니다. Windows가 곡 정보와 타임라인을 제공하면 SpotMusic은 재생 위치 이동까지 따라갑니다. 타임라인이 없다면 곡명만 표시합니다. [Windows 미디어 세션 API](https://learn.microsoft.com/en-us/uwp/api/windows.media.control.globalsystemmediatransportcontrolssessionmanager)

Android에서는 닉네임 저장 후 앱의 **음악 감지를 위한 알림 접근 설정**에서 SpotMusic을 허용합니다. 연결 중에는 백그라운드에서 동기화되며, SpotMusic 알림의 **연결 끊기**로 종료할 수 있습니다. [Android MediaSessionManager](https://developer.android.com/reference/android/media/session/MediaSessionManager)

Play Protect가 GitHub APK를 **기기 보호를 위해 차단**했다고 표시할 수 있습니다. Android의 다른 앱 재생 상태를 감지하는 데 사용하는 알림 접근 권한에 적용되는 설치 제한입니다. [Google Play Protect 개발자 안내](https://developers.google.com/android/play-protect/warning-dev-guidance) · [Android 개인정보 처리방침](android/PRIVACY.md)

기본 연결 주소는 `http://127.0.0.1:8765`로, Paper와 도우미가 같은 PC에 있을 때 사용할 수 있습니다. 다른 PC에서는 도우미가 접속할 수 있는 HTTPS 주소가 필요합니다. SpotMusic은 로컬 HTTP 서버를 시작하고 설정된 HTTPS 주소를 연결 코드에 넣습니다. HTTPS 주소를 만드는 데 필요한 DNS, 인증서, 공유기 설정은 서버 운영 환경에서 구성합니다.

### 다른 PC에서 연결하기

#### 도메인이나 포트 포워딩 없이 Tailscale Funnel 사용

1. **Paper가 실행되는 PC**에만 Tailscale을 설치하고 로그인합니다. Windows라면 관리자 PowerShell에서 다음 명령을 실행합니다. 최초 실행 시 브라우저에서 Funnel 활성화를 승인합니다. `8765`를 바꿨다면 명령의 마지막 포트도 맞춥니다. [Tailscale 설치](https://tailscale.com/docs/install) · [Funnel 활성화](https://tailscale.com/docs/features/tailscale-funnel)

   ```powershell
   tailscale funnel --bg --https=8443 http://127.0.0.1:8765
   ```

2. 서버의 `plugins/SpotMusic/config.yml`을 다음처럼 설정한 뒤 `/lyrics reload`를 실행합니다.

   ```yaml
   playback-bridge:
     enabled: true
     port: 8765
     public-url: 'tailscale'
   ```

3. Minecraft에서 `/lyrics link`를 실행합니다. SpotMusic이 공개 Funnel의 HTTPS 주소를 찾아 코드에 넣습니다. Windows 또는 Android 도우미에 이 링크로 서버를 등록합니다.

서버에서 `tailscale funnel status`로 연결 주소를 확인할 수 있습니다. 이 구성에서 `8443`은 Tailscale이 제공하는 공개 HTTPS 포트이며, 공유기에서 열 필요가 없습니다. 이 Funnel을 끄려면 서버에서 `tailscale funnel --https=8443 off`를 실행합니다. 같은 PC에서만 쓰려면 `public-url: ''`로 돌아갑니다. [Funnel CLI 설명](https://tailscale.com/docs/reference/tailscale-cli/funnel)

#### 직접 HTTPS 주소 설정

공인 인터넷에서 접속할 수 있는 서버라면 Paper와 같은 PC에 Caddy를 설치합니다. 사용할 도메인(예시의 `music.example.com`)의 DNS를 서버 공인 IP로 연결하고, TCP 80·443이 Caddy에 도달하도록 방화벽과 필요한 경우 공유기를 설정합니다. `8765`는 Caddy가 같은 PC에서 접속하는 포트입니다. [Caddy HTTPS 설정](https://caddyserver.com/docs/quick-starts/https)

다음 예시에서 도메인을 바꿔 `Caddyfile`로 저장합니다.

```caddyfile
music.example.com {
    @spotmusic path /spotmusic/v1/pair /spotmusic/v1/playback
    reverse_proxy @spotmusic 127.0.0.1:8765
    respond 404
}
```

`caddy validate --config Caddyfile --adapter caddyfile`로 설정을 확인한 뒤 같은 폴더에서 `caddy run --config Caddyfile --adapter caddyfile`로 실행합니다. Caddy가 이미 실행 중이면 기존 설정에 사이트를 추가하고 `caddy reload --config Caddyfile --adapter caddyfile`을 사용합니다. [Caddy 명령어](https://caddyserver.com/docs/command-line)

공유기에서 포트를 열기 어렵다면 Cloudflare Tunnel을 사용할 수 있습니다. Paper와 같은 PC에서 `cloudflared`를 실행하고, Cloudflare에서 관리하는 도메인에 공개 호스트 이름을 추가해 서비스 주소를 `http://127.0.0.1:8765`로 지정합니다. 도우미는 등록 링크를 사용하므로 별도의 웹 로그인 화면이 필요한 라우트에는 연결할 수 없습니다. [Cloudflare Tunnel 설정](https://developers.cloudflare.com/tunnel/get-started/)

두 방법 모두 서버의 `plugins/SpotMusic/config.yml`에 실제 HTTPS 주소를 입력합니다.

```yaml
playback-bridge:
  enabled: true
  port: 8765
  public-url: 'https://music.example.com'
```

`/lyrics reload`를 실행한 뒤 다른 PC에서 `curl.exe -i https://music.example.com/spotmusic/v1/pair`를 실행합니다. `405 Method Not Allowed`와 `Allow: POST`가 오면 브리지까지 연결된 것입니다. Minecraft에서 새로 `/lyrics link`를 실행하고 등록 링크를 다른 PC의 SpotMusic 도우미에 입력합니다.

도우미는 곡 제목, 가수, 앨범, 곡 길이와 재생 상태·재생 위치를 연결한 Paper 서버에 전송합니다. 서버는 곡을 찾을 때 제목, 가수, 앨범, 길이만 LRCLIB에 보냅니다. 재생 중인 곡과 가사의 공개 범위는 `/lyrics`에서 설정합니다. 연결 코드와 토큰은 메모리에만 유지됩니다.

## 수동으로 가사 불러오기

- 유튜브 등에서 도우미가 영상 제목을 받으면 따옴표 안의 곡명, `가수 - 제목`, `제목 / 가수`와 괄호 안의 다른 언어 표기를 검색 후보로 사용합니다. 공식 영상 표시와 피처링 표기를 정리하고 가사 제공자 우선순위에 따라 검색합니다. `【가수】제목`, `가수 _ 제목` 형식도 지원합니다. 영상에 별도 인트로가 있으면 곡별 오프셋으로 맞춰 주세요.
- 라이브 영상에서는 `Live Clip`, 공연명, 공식 영상 표시를 정리하고 공식 채널명을 참고해 곡명과 가수를 구분합니다. 예를 들어 `이지금 [IU Official]` 채널의 `IU 'Love wins all' Live Clip (2024 IU HEREH WORLD TOUR CONCERT ENCORE : THE WINNING)`은 `IU`와 `Love wins all`로 검색합니다. `제목 by 가수`, `가수 | 제목`, `제목 | 가수`도 인식합니다. 라이브와 음원은 가사 진행 속도가 다를 수 있습니다.
- 영상에 적힌 가수명과 곡명으로 싱크를 찾지 못하면 [MyMemory](https://mymemory.translated.net/doc/usagelimits.php)에 해당 이름과 제목을 보내 영어·일본어 번역을 요청합니다. 제공자마다 원문과 번역을 섞은 후보를 최대 6개 더 검색합니다. 번역은 공식 발매명과 다를 수 있습니다. MyMemory는 별도 키가 필요 없으며 번역 서비스에 장애가 있거나 한도를 소진해도 원문 검색은 계속됩니다. 외부 번역을 끄려면 `config.yml`의 `lyric-providers.translate-video-search`를 `false`로 바꾸고 `/lyrics reload`를 실행하세요.
- MyMemory가 한도 초과, 오류, 시간 초과로 번역을 반환하지 못하면 해당 항목만 Google → Microsoft 순으로 다시 시도합니다. 기본 보조 수단은 [ivLyrics의 Google 번역 방식](https://github.com/ivLis-Studio/ivLyrics/blob/main/src/providers/ai/Addon_AI_GoogleTranslate.js)을 참고한 키 없는 Google 웹 번역입니다. 비공식 웹 호출이므로 제한되거나 동작이 변경될 수 있습니다. 아래 공식 API는 선택 사항이며 사용량에 따라 요금이 발생할 수 있습니다.
  - [Google Cloud Translation Basic v2](https://docs.cloud.google.com/translate/docs/authentication)로 Google 웹 번역을 대체하려면 서버 환경 변수 `SPOTMUSIC_GOOGLE_TRANSLATE_KEY`를 설정하세요.
  - [Microsoft Azure Translator](https://learn.microsoft.com/en-us/azure/ai-services/translator/text-translation/how-to/use-rest-api)는 Google 번역도 실패하고 `SPOTMUSIC_AZURE_TRANSLATOR_KEY`가 설정된 경우에만 사용합니다. 지역 리소스라면 `SPOTMUSIC_AZURE_TRANSLATOR_REGION`에 해당 지역 코드를 지정하세요.
  - 서버 실행 계정에 환경 변수를 설정한 뒤 서버 프로세스를 재시작하세요. 플레이어의 AI 번역 키는 사용하지 않습니다.
- `/lyrics find 제목`만으로 싱크 가사를 검색합니다. 동명곡이나 여러 버전을 구분하려면 `/lyrics find 제목 | 가수 | 앨범 | 곡 길이(초)`를 사용하세요. Windows 자동 싱크 중에 `/lyrics find` 또는 `/lyrics local`로 가사를 지정하면 연결을 유지하고 현재 재생 위치에 바로 맞춥니다. 이후 일시정지와 재생 위치 이동도 Windows를 따릅니다.
- `.lrc` 또는 `.lyricsfile.yaml` 파일을 `plugins/SpotMusic/lyrics/`에 넣고 `/lyrics local 파일ID`로 불러옵니다. 예를 들어 `night-walk.lrc`의 파일 ID는 `night-walk`입니다. LRC의 `[ar:가수]`, `[ti:제목]`이나 Lyricsfile의 메타데이터에서 곡명을 읽습니다. [Lyricsfile 형식](https://lrclib.net/lyricsfile)
- 곡을 불러온 뒤 외부 플레이어에서 곡을 시작하면서 `/lyrics start`를 실행합니다. 이미 재생 중이면 `/lyrics start 42.5`처럼 현재 위치를 초 단위로 입력합니다. `/lyrics pause`, `/lyrics seek 42.5`, `/lyrics stop`도 사용할 수 있습니다.
- 타이밍이 있는 단어는 순서대로 강조됩니다. 줄 타이밍만 있는 곡은 줄 단위로 바뀝니다.

자동·수동 조회 결과는 검색한 플레이어의 채팅에만 표시합니다. 서버 콘솔에는 검색 모드, 곡 정보, Windows 재생 위치 유무와 각 제공자의 HTTP 상태가 기록됩니다. 가사를 찾았어도 Windows 재생 위치가 아직 없으면 위치 정보가 도착할 때까지 기다립니다. 타임라인에서 가사 줄이 없는 구간과 간주 표시는 `...`으로 표시됩니다. 끝 시각이 없는 긴 LRC 줄의 여백은 추정합니다. [LRCLIB API 문서](https://lrclib.net/docs)

## `/lyrics` 설정

거리, 크기, 전역 싱크 오프셋, 곡별 싱크 오프셋을 설정합니다. 오프셋 두 값을 더해서 적용하며, 양수는 가사를 앞당깁니다. 좌클릭과 우클릭으로 값을 조절하고, 버리기 키(기본 `Q`)로 해당 항목을 초기화합니다. 물결과 잔상 효과는 고정 표시로 바꿀 수 있습니다. 머리 위 곡명 공개와 내 가사 표시는 각각 끌 수 있습니다. 설정은 Minecraft 플레이어 UUID별로 저장됩니다.

- **가사 배치**에서 **고정**, **시야 따라가기**, **주변**을 전환합니다. 고정은 보는 방향의 중앙 아래, 시야 따라가기는 바라보는 쪽 앞에서 움직이는 가사, 주변은 캐릭터 몸 방향을 기준으로 옆과 뒤에 떠다니는 가사를 표시합니다. 이전 버전의 배치는 새 이름에 맞춰 이어집니다.
- **다른 플레이어에게 내 가사 공개**를 켜면 다른 플레이어들에게 가사가 표시됩니다. 기본값은 꺼짐이며, **내 가사 표시**와 **머리 위 곡명 공개**는 각각 설정할 수 있습니다.
- **보스바에 곡명 표시**는 재생 중인 `아티스트 - 곡 제목`을 내 화면 위에 띄웁니다. 기본값은 켜짐이며, 싱크 가사를 찾지 못한 곡도 표시합니다. 일시정지하거나 재생을 종료하면 사라집니다.
- **가사 및 보스바 색상**에서 기본 가사, 현재 싱크 강조, 이미 지나간 가사, 발음, 번역의 색을 각각 바꿀 수 있습니다. 가사 색에는 팔레트와 `#RRGGBB` 직접 입력을 지원합니다. 보스바는 Minecraft의 기본 색 7가지 중에서 고를 수 있으며, **보스바에 곡명 표시** 버튼을 우클릭해 색상 선택 창을 바로 열 수도 있습니다.
- **가사 제공자 우선순위** 상자에서 옮길 제공자 아이템을 클릭한 뒤 원하는 위치의 아이템을 클릭합니다. 두 위치가 바뀌고 왼쪽부터 조회합니다. 우선 제공자에서 싱크를 찾지 못하면 다음 제공자를 시도합니다. Open Lyrics는 LRCMux의 Lyricsfile API를 이용합니다. [LRCMux API](https://lrcmux.dev/docs)
- lrc.red는 웹사이트와 이메일을 요청에 포함합니다. Minecraft 서버 링크의 웹사이트와 `lrclib.contact`의 이메일을 자동으로 조합할 수 있습니다. OP가 `/lyrics lrcred <HTTPS 웹사이트 주소> <이메일>`을 사용하여 두 값을 직접 등록할 수도 있습니다. [lrc.red API](https://lrc.red/api)

## AI 발음과 번역

`/lyrics` → **AI 가사**에서 OpenAI 또는 Google Gemini를 선택합니다. OP는 **API 키 사용 방식**에서 서버 전체에 적용할 방식을 바꿀 수 있습니다. `config.yml`의 `ai.key-mode`에서도 설정할 수 있습니다.

- **운영자 공용** (`shared`, 기본값)은 OP가 등록한 제공자별 키를 함께 사용합니다. 서버의 `OPENAI_API_KEY`나 `GEMINI_API_KEY` 환경 변수로 공용 키를 제공하면 게임에서 입력하거나 플러그인 파일에 저장할 필요가 없습니다. 게임에서 입력한 공용 키가 있으면 그 값을 먼저 사용합니다.
- **플레이어별** (`personal`)은 연결한 도우미가 OpenAI 또는 Gemini에 직접 요청합니다. 개인 키는 Windows 계정이나 Android Keystore로 암호화해 해당 기기에 저장하며 Paper 서버로 전송하지 않습니다. 서버와는 **HTTPS**로 가사 조각과 번역 결과를 주고받습니다. 키는 등록한 서버 주소에만 사용되며, 가사 번역은 본인 AI 계정의 사용량에 포함됩니다.

**개인 키 등록**은 HTTPS로 연결한 도우미의 **AI 설정**에서 제공자를 골라 **키 저장**을 누릅니다. 같은 화면에서 키를 삭제하거나, 텍스트 모델을 불러와 선택하고 연결을 테스트할 수 있습니다. 도우미에서 적용한 제공자와 모델은 Minecraft의 `/lyrics`에도 반영됩니다. Windows 도우미에서 이전에 등록한 키는 같은 Windows 계정과 서버 주소에서 그대로 사용할 수 있습니다. 이전 버전에서 게임 안에 입력한 개인 키는 제공자에서 폐기하고 새 키를 등록하세요.

**공용 키**를 게임에서 입력하면 서버 플러그인 폴더의 `plugins/SpotMusic/ai-keys.yml`에 AES-GCM으로 암호화해 저장합니다. 마스터 키는 기본적으로 같은 폴더의 `ai-master.key`에 생성됩니다. 두 파일을 읽을 수 있는 운영자는 공용 키를 복호화할 수 있습니다. 마스터 키를 파일 밖에 보관하려면 서버 환경 변수 `SPOTMUSIC_AI_MASTER_KEY`에 Base64로 인코딩한 32바이트 키를 설정하세요. 기존 암호문에 적용하려면 현재 `ai-master.key`와 동일한 값이 필요합니다.

**AI 모델 선택**에는 현재 사용하는 API 키로 조회한 목록 중 가사 번역에 사용할 수 있는 텍스트 출력 모델만 표시합니다. 책 아이템을 눌러 선택하면 플레이어별·제공자별로 저장되며, **서버 기본 모델**로 돌아갈 수 있습니다. 서버 기본값은 `config.yml`의 `ai.openai-model`과 `ai.gemini-model`에서 바꿀 수 있습니다. [OpenAI 모델 목록 API](https://developers.openai.com/api/reference/resources/models/methods/list) · [Gemini 모델 목록 API](https://aistudio.google.com/api-reference/models/list-models)

**가사 원문 언어**는 기본값이 자동 감지이며 직접 지정할 수 있습니다. **번역 도착어**는 한국어가 기본값이고 같은 메뉴에서 바꿀 수 있습니다. 발음은 원래 소리를 한글로 적고 번역은 선택한 도착어로 표시합니다. 성공, 실패, 원문과 도착어가 같아서 생략한 경우는 해당 플레이어의 채팅에만 알려줍니다. **AI 다시 요청**은 현재 곡 전체를 다시 요청합니다. 일반적인 길이의 곡은 발음과 번역을 함께 한 번에 요청합니다. 도우미의 한도를 넘는 긴 가사는 순서대로 나눠 요청하며, 현재 곡의 요청이 진행 중이면 다시 누른 요청은 중복 전송하지 않습니다.

**AI 연결 테스트**는 가사 대신 짧은 테스트 문장으로 현재 API 키와 모델을 확인합니다. 공용 모드에서 Gemini 기본 모델의 Interactions 요청이 HTTP 503을 받으면 서버의 `Retry-After`를 지킨 뒤 Flash 모델의 `generateContent` 경로를 시도합니다. 개인 모드에서도 최신 Windows 도우미가 제공자의 재시도 대기 시간을 서버로 전달합니다. Gemini가 일시적으로 응답하지 않으면 설정된 대체 모델을 시도합니다. 곡 전체를 우선 요청하고, 시간 초과가 난 큰 요청은 나눠서 재시도합니다. 대체 모델은 `ai.gemini-fallback-model`에서 바꿀 수 있습니다. 개인 모드의 도우미는 Gemini의 `generateContent` 경로를 사용합니다. [Gemini 오류 안내](https://aistudio.google.com/docs/api-errors)

번역 도착어가 한국어라면 한글로만 된 구간의 번역 요청을 생략합니다. 한 줄에 한글과 외국어가 섞이면 외국어 부분만 번역하고 한글은 그대로 표시합니다. 한글 발음 표기도 외국어 부분에만 적용됩니다. AI 응답은 원래 타임라인의 각 줄 아래에 표시됩니다. API 계정의 사용량이 발생할 수 있습니다.



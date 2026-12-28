# 까치 (Magpie)

X, 유튜브, 인스타그램 등의 링크로 사진과 영상을 저장하는 앱입니다. 영상은 yt-dlp가, 사진 글은 gallery-dl이 지원하는 사이트에서 되고, 둘 다 모르는 사이트 몇 곳은 까치가 직접 읽습니다. 안드로이드, 윈도우, 리눅스에서 됩니다.

*Magpie saves videos and photos from X, YouTube, Instagram and other sites on Android, Windows and Linux. The interface is Korean for now.*

## 받기

[최신 버전](https://github.com/h4ru1012/magpie/releases/latest)에서 맞는 파일을 받으세요. 그다음부터는 앱이 새 버전을 스스로 찾습니다.

| | 파일 | 설치 |
|---|---|---|
| 윈도우 (64비트) | `Magpie_…_windows_x64_setup.exe` | 실행. 관리자 권한은 필요 없습니다 |
| 리눅스 (x86_64) | `Magpie_…_linux_x64.run` | `bash Magpie_…_linux_x64.run` |
| 안드로이드 10 이상 (arm64) | `Magpie_…_android_arm64.apk` | 열어서 설치 |

코드 서명 인증서가 없어 윈도우나 Play 프로텍트가 처음 보는 앱이라고 알릴 수 있습니다.

데스크톱판은 처음 실행할 때 yt-dlp, ffmpeg, QuickJS를 각 프로젝트의 배포처에서 받습니다. gallery-dl은 처음 필요할 때 받습니다(안드로이드 포함, 해시 확인).

## 할 수 있는 것

- YouTube 게시물(커뮤니티 글), Threads, 텔레그램(공개 채널), Lemon8, Giphy, note, 아메블로, 브런치, 벨로그와 국내 커뮤니티(에펨코리아, 루리웹, 인벤, 클리앙, 엠엘비파크, 네이트판, 인스티즈, 오늘의유머, 개드립, 웃긴대학, SLR클럽, 82cook, 이토랜드)의 공개 글에서 사진과 영상 받기. 글 링크만 됩니다
- 화질, 소리만, 자막, 구간을 정해 받기. 재생목록·채널·계정은 목록을 보고 고르기. 생방송 녹화
- 링크 여러 개를 한꺼번에 받기. 붙여넣을 때마다 쌓이고, 글이 섞여 있으면 링크를 찾아 고르게 합니다
- 잠시 멈췄다 이어받기(앱을 껐다 켜도), 기다리는 것의 순서 바꾸기, 실패하면 알아서 다시 시도하거나 한꺼번에 다시 시도, 속도와 동시 개수 제한
- 구독한 계정·채널에 새로 올라온 것 받기. 구독마다 화질·폴더를 따로 정하고 제목·쇼츠·길이로 거르기
- 목록에서 찾기와 정렬, 그림으로 보기, 여러 개 골라 한꺼번에 처리, 즐겨찾기와 태그, 통계, 같은 파일 정리, 백업
- 앱 안에서 재생하고 밀어서 넘기기, 사진 확대
- 저장 폴더에 있는 파일로 목록 되살리기
- GIF 만들기, 용량 줄이기, 자르기, 장면을 사진으로 저장
- 윈도우·리눅스: 링크 끌어다 놓기, 트레이, 브라우저 확장(크롬·엣지·브레이브, 설정에서 켜고 안내대로 추가)
- 안드로이드: 빠른 설정 타일, 다 받으면 알림, 앱 잠금과 비공개 저장, 저장 폴더(SD 카드) 고르기, 와이파이에서만 받기

## 로그인

로그인해야 보이는 영상은 앱에서 그 사이트에 본인 계정으로 로그인하면 받을 수 있습니다. 로그인 정보는 이 기기에만 저장됩니다. 곧 만료되거나 끊긴 로그인은 앱이 미리 알려 줍니다.

## 업데이트

앱은 이 저장소의 릴리스에서 `latest.json`을 읽습니다. 목록의 서명과 파일의 SHA-256이 모두 맞을 때만 설치합니다.

## 빌드

JDK 21, Android SDK, Rust가 필요합니다.

    ./gradlew :core:test              # 테스트
    ./gradlew :app:assembleDebug      # 안드로이드
    ./gradlew :desktop:run            # 데스크톱 실행

- `core/` 공통 코드, `ui/` 두 앱이 같이 쓰는 화면 부품, `app/` 안드로이드, `desktop/` 윈도우·리눅스, `installer/` 설치 프로그램
- 직접 빌드해 배포한다면 `core/…/Update.kt`의 주소와 공개 키를 본인 것으로 바꾸세요.

## 라이선스

[GPL-3.0](LICENSE). Copyright © 2026 h4ru

쓰는 것: [yt-dlp](https://github.com/yt-dlp/yt-dlp), [youtubedl-android](https://github.com/JunkFood02/youtubedl-android) (GPL-3.0, 안드로이드판에 포함), [gallery-dl](https://codeberg.org/mikf/gallery-dl) (GPL-2.0, 별도 프로그램으로 실행), [FFmpeg](https://ffmpeg.org), [QuickJS-ng](https://github.com/quickjs-ng/quickjs), [Compose Multiplatform](https://github.com/JetBrains/compose-multiplatform), [egui](https://github.com/emilk/egui). [Public Suffix List](https://publicsuffix.org) (MPL-2.0). 각각의 라이선스를 따릅니다.

받을 권리가 있는 영상에만 쓰고, 각 사이트의 약관과 저작권을 지켜 주세요.

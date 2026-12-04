# Voryve RC5 개인용 미리보기

로그인 없이도 홈에서 국가별 차트와 검색을 사용할 수 있습니다. YouTube·Shorts·Reels는 각각 바로 여는 버튼으로 바뀌었고, 빠진 동영상 구성 요소는 홈에 오류를 표시합니다. 저장 계정 확인과 추천 요청의 순서, 같은 계정 재로그인·채널 전환 후 추천 갱신도 수정했습니다.

[RC5 다운로드](https://github.com/lowshot31/quietscroll-music/releases/tag/v1.0.0-rc.5) · [새 기능 사용법](docs/rc5-features.md) · [검증 범위](docs/verification.md)

- 한국·미국·일본 등 8개 국가의 공개 Top 50. 순위 곡을 누르면 음악 검색으로 이동합니다.
- 음악 다운로드 시 선택 언어의 가사 저장. 번역을 받지 못하면 원문으로 저장합니다.
- YouTube 일반 영상·쇼츠를 소리 포함 MP4로 저장. AVC/AAC, 최대 720p 중 제공되는 화질을 사용합니다.
- 앱 언어와 다운로드 가사 언어를 따로 선택합니다. PC 한국어 리소스와 즉시 언어 전환도 보완했습니다.
- Windows ZIP은 RC4보다 약 12% 작습니다. 전체 구성 요소를 설치하는 MSI도 제공합니다.

iOS는 Codemagic Xcode 27.1에서 빌드했습니다. 실제 iPhone 설치·화면 조작·사용자 계정 추천 복구와 모바일 영상 저장의 실기기 검사는 남아 있습니다. **서버가 만료시킨 계정은 다시 연결해야 합니다.** 저장 프로필의 사진이 남아 있는 것과 서버 로그인 유효성은 다릅니다.

브라우저 연결은 iPhone의 Safari 기본 브라우저 + 동봉 확장, Android의 Firefox 확장을 사용합니다. Chrome 웹 로그인은 자동으로 앱에 옮겨지지 않습니다. [로그인 연결 안내](docs/browser-login-design.md) · [로그인 유지기간](docs/session-lifetime.md)

---

# Voryve

Laya 기반 네이티브 음악 재생과 QuietScroll의 YouTube·Shorts·Reels를 한 앱에서 사용하는 공개 프로젝트입니다. GPLv3이며 Laya·BitChord 원 저작자와 라이선스를 유지합니다.

## 기능

- 공급원이 제공하는 FLAC/ALAC 등 무손실 음원과 YouTube 대체 재생
- 다운로드·오프라인 보관함·표지·메타데이터·로컬 파일 재생
- 실제 재생 형식 표시와 Wi-Fi/모바일 음질 설정
- 음악 홈의 동영상 버튼으로 일반 YouTube·쇼츠·릴스 전환
- 동영상 모드에서 자동 넘김·재생 위치·배속·광고 필터·몰입 조작부
- 화면을 끈 음악 재생과 재생 대기열은 네이티브 엔진이 담당

Android와 iOS는 같은 앱 안에서 모드를 바꿉니다. Windows는 같은 설치 패키지의 동영상 구성 요소를 필요할 때만 실행하고, 음악으로 돌아오면 종료합니다. 음악 모드에서 동영상 웹 플레이어를 계속 실행하지 않습니다.

## 현재 상태

[1.0.0 RC5 다운로드](https://github.com/lowshot31/quietscroll-music/releases/tag/v1.0.0-rc.5)에서 Android APK, iOS IPA, Windows ZIP·MSI을 제공합니다. iOS는 Codemagic의 Xcode 27.1에서 새로 컴파일하고, 내려받은 실제 IPA의 ARM64 실행 파일·앱 ID·백그라운드 오디오·영상 자원·서명 권한과 해시를 다시 확인했습니다. 플랫폼별 검증 범위는 [검증 기록](docs/verification.md)에 적었습니다.

- Android: APK, 기존 QuietScroll 앱 ID 유지. 업데이트 파일은 기존 로컬 서명 키로 서명합니다.
- iOS: iOS 17 이상, SideStore 등에서 개인 서명이 필요한 IPA. Apple 계정 로그인 없이 빌드합니다.
- Windows: Java와 동영상 구성 요소를 포함한 휴대용 ZIP. 별도 Java 설치가 필요하지 않습니다.

기존 0.x Music의 로컬 보관함·감상 기록을 새 네이티브 보관함으로 자동 이전하는 기능은 이번 RC에 포함하지 않았습니다. 같은 앱 ID로 설치되더라도 보관함 저장 방식이 같다는 뜻은 아닙니다. 기존 안정판 안내는 [다운로드 저장소](https://github.com/lowshot31/quietscroll-downloads)에 남아 있습니다.

## 설치

- Android: ARM64 APK를 내려받아 설치합니다. 기존 QuietScroll과 같은 앱 ID·로컬 서명 인증서입니다.
- iPhone: iOS 17 이상 대상 IPA입니다. SideStore에서 개인 서명해 설치합니다. 실제 iPhone 실행 검사는 남아 있습니다.
- Windows: MSI로 설치하거나 ZIP 전체를 압축 해제한 폴더에서 Voryve.exe를 실행합니다. Java와 동영상 구성 요소를 포함합니다.

기존 RC1용 SideStore 소스는 아래 주소입니다. RC5 미리보기는 이 목록에 자동 반영하지 않으므로 릴리즈의 IPA를 직접 설치하세요.

https://raw.githubusercontent.com/lowshot31/quietscroll-music/main/sidestore/source.json

SideStore의 개인 서명·갱신 조건은 그대로 적용됩니다. CI는 Apple 계정 인증 정보 없이 빌드합니다. 플랫폼별 실제 빌드 커밋과 원본 소스 압축 주소는 릴리즈의 BUILD-SOURCES.json에 기록했습니다.

## 음질과 개인정보

무손실 음원은 설정된 공급원에 실제로 있을 때 사용합니다. YouTube 음원을 FLAC으로 변환해 복구된 무손실로 표시하지 않습니다. 외부 무손실 공급원은 사용자의 브라우저 검증과 서버 가용성에 의존합니다.

음원 서비스는 정상 재생·검색을 위해 네트워크 요청을 받습니다. 포크에서는 원본의 설치 실행 수 전송과 외부 브라우저 쿠키를 자동 재탐색하는 갱신 경로를 사용하지 않습니다. 계정 로그인·명시적 가져오기는 사용자가 선택하는 동작입니다. 개인 인증 정보·서명 키는 공개 소스에 포함하지 않습니다.

## 빌드와 검사

Android·Windows와 공유 JVM 검사는 GitHub Actions의 Build QuietScroll unified app을 수동 실행합니다. iOS는 Codemagic의 unified-ios 워크플로를 사용하며, 무료 Mac mini M2에서 Java 21·Xcode 27.1로 빌드합니다. Apple 계정이나 인증서 없이 IPA를 만들고, 설치 시 SideStore에서 개인 서명합니다. 두 CI는 같은 iOS 컴파일·패키지 검증 스크립트를 실행합니다. tools/check_fork.py는 자원 일치·플랫폼 연결·공개 제품 설정을 확인하고, tools/verify_distribution.py는 생성된 실제 배포 파일을 검사합니다.

네이티브 재생은 음소거 상태에서 확인합니다. 실제 기기의 배터리 소모율을 시뮬레이터 CPU나 컴파일 성공으로 대신 안내하지 않습니다.

원 프로젝트 설명은 README.upstream.md, 출처와 변경 내용은 UPSTREAM.md, 라이선스는 LICENSE를 참조하세요.

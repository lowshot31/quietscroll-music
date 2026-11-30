# 1.0.0 RC 검증 기록

Android/Windows 런타임 소스 기준은 ffe8d1b4이다. iOS는 메인 큐 재개 보강 7d48e6d9를 포함한 소스 9388ba01을 Codemagic의 기존 무료 M2 앱에서 빌드 중이다. GitHub 중복 iOS 작업은 중단했다. 배포 도구와 문서의 후속 변경은 음악/영상 런타임을 바꾸지 않는다. 검사한 Android·Windows RC는 공개했고, iOS IPA는 컴파일과 패키지 확인이 끝나면 같은 릴리즈에 추가한다.

## 실행한 검사

- Codemagic Mac M2·Xcode 27.1에서 네이티브 보조 검사 6개 통과. 언어 전환, 서명 그룹 해석, Now Playing 실행 경로, 레이아웃 경계, 재생 길이, 파일 미리 읽기 계획 검사이며 iPhone 실기기/UI 검사와 구별한다.

- 공통 JVM 테스트 244개 통과. 파일 형식 검사 7개를 포함한다.
- 첫 전체 PC 검사에서 UI 42개와 데스크톱 360개 통과. 이후 파일 검증 3개와 네이티브 음악→동영상→음악 수명 검사 1개도 통과했다. 최신 전체 CI 결과는 별도로 확인한다.
- 실제 PC 패키지에서 음악 홈 표시와 동영상 모드 실행 확인.
- 패키지 동영상 화면에서 실제 YouTube Shorts 재생 시간이 증가하고, 끝부분에 도달한 뒤 다른 쇼츠로 자동 이동하는 것을 확인했다. 음성 출력은 프로세스 수준에서 차단했다.
- 동영상 조작부를 430 CSS 픽셀로 검사해 가로 넘침이 없었다. 조작부와 별도 동영상 surface의 캡처를 구분한다.
- 오프라인 WAV를 파일에서 직접 열어 PCM을 디코딩했다. 오디오 장치를 열지 않는 검사다. 오류 HTML, 중단 전송, 가짜 FLAC 확장자는 거부한다.
- 최종 Android APK의 실제 컴파일·자원 패키지 검사 통과. 기존 APK와 로컬 서명 인증서가 일치함을 확인하고 ARM64 변환을 지원하는 x86_64 에뮬레이터에서 업데이트 설치했다. 초기 안내 없이 음악 홈을 열고, 동영상 모드와 실제 Shorts 재생 화면을 확인했다. 자동 스크롤을 켠 뒤 추가 조작 없이 다른 쇼츠로 이동하고 작동 상태가 표시됨을 확인했다. 자동 스크롤을 끈 뒤 음악으로 복귀했으며 최상위 Activity가 네이티브 MainActivity임을 확인했다.
- 최종 Windows ZIP에는 Java와 동영상 런타임이 포함되고, 임베드된 영상 엔진 자원의 SHA-256이 원본 manifest와 일치했다.

## 아직 구분해야 하는 항목

- 실제 iPhone 설치, 화면 잠금 이후 다음 곡·표지·음량·패스키 로그인.
- 사용자가 외부 공급원 브라우저 검증을 마친 상태의 실제 FLAC 공급원 재생과 다운로드. CAPTCHA나 계정 로그인을 자동으로 수행하지 않았다.
- 실제 Android/iPhone의 배터리 소모와 첫 곡 네트워크 대기 시간.
- Instagram 로그인 이후 실제 Reels 자동 넘김. 로그인하지 않은 화면 연결과 기능 구현을 실제 계정 재생 검증으로 대신하지 않는다.
- 광고 필터는 사이트 변경과 서버 응답에 의존한다. 모든 광고가 영구 차단된다고 표시하지 않는다.

## 다시 실행

- python tools/check_fork.py
- gradle :shared:jvmTest :desktopUi:jvmTest :desktopApp:test
- video/desktop에서 npm ci와 npm run dist 후 node ../../tools/smoke_video.cjs
- python tools/verify_distribution.py android|ios|windows 배포파일

PC 재생 검사는 QUIETSCROLL_QA_MUTE=1로 실행한다. named pipe 수명 검사는 이 환경 변수와 실제 동영상 런타임이 있어야 실행하며, 나머지 환경에서는 건너뛴다.

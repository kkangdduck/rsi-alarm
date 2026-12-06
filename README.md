# RSI 알람 (안드로이드)

비트코인·리플 등 코인의 RSI가 하한 미만 / 상한 이상이 되면 다른 앱을 쓰는 중에도 알람을 울리는 앱입니다.

## APK 만들기 — 방법 A: GitHub (PC에 설치할 것 없음)

1. github.com 에 로그인하고 새 저장소(New repository)를 만듭니다. Private 으로 해도 됩니다.
2. 저장소 화면에서 "uploading an existing file" 을 누르고, 이 폴더 **안의 내용 전체**(`.github` 폴더 포함)를 끌어다 놓은 뒤 Commit 합니다.
3. 상단 **Actions** 탭 → "Build APK" 실행이 끝나면(약 3~5분) 클릭 → 아래 **Artifacts** 의 `RSI-alarm-apk` 를 내려받습니다.
4. 압축을 풀면 `app-debug.apk` 가 나옵니다. 갤럭시로 옮겨 설치합니다.

## APK 만들기 — 방법 B: Android Studio

1. Android Studio 에서 이 폴더를 엽니다(Open).
2. 동기화가 끝나면 메뉴 Build → Build App Bundle(s) / APK(s) → Build APK(s).
3. `app/build/outputs/apk/debug/app-debug.apk` 를 갤럭시로 옮겨 설치합니다.

## 갤럭시에서 설정

1. APK 설치 시 "출처를 알 수 없는 앱 설치" 허용이 필요합니다.
2. 앱을 열고 「감시 시작」→ 알림 권한을 허용합니다.
3. 「배터리 최적화 해제」를 눌러 허용합니다. (안 하면 화면이 오래 꺼져 있을 때 감시가 멈출 수 있습니다.)
4. 「알람 소리 테스트」로 소리를 확인합니다. 알람은 '알람' 음량으로 울립니다.

## 동작

- 30초마다 시세를 받아 RSI(와일더 방식, 기본 14, 진행 중인 봉 포함)를 계산합니다.
- 구간에 들어갈 때 한 번 울리고(최대 60초), 정상 구간으로 돌아왔다가 다시 들어가면 또 울립니다.
- 시세는 바이낸스(USDT) 또는 업비트(원화) 공개 API 를 씁니다.

# 내 돌핀

BYD 돌핀 국내판에서 쓰는 개인용 차량 화면 앱. 지금은 **1단계 진단 앱**이다.
지켜야 할 안전 규칙과 전체 계획은 [SPEC.md](SPEC.md)에 있다.

## 단계별 상태

| 단계 | 상태 |
|---|---|
| 1. 진단 앱 | 앱 제작됨, **차에서 아직 시험하지 않음** |
| 2~5 | 시작 전 |

## 빌드

JDK 21과 Android SDK(platform 35, build-tools 35)가 필요하다.

```bash
export ANDROID_HOME=/path/to/android-sdk
export DOLPHIN_KEYSTORE_PROPS=/path/to/keystore.properties   # 백업해 둔 서명 키
./gradlew testReleaseUnitTest lintRelease assembleRelease
```

서명 키 없이 빌드하면 설치할 수 없는 APK가 나온다. 새 키를 만들면 기존 앱 위에 업데이트할 수 없으니
반드시 백업한 키를 쓴다. 키와 진단 결과는 Git에 올리지 않는다.

## 구조

- `vehicle/` 차량 읽기 인터페이스, 실제 구현, PC용 가짜 구현, 판정. `get`/`is` 메서드만 부를 수 있다.
- `adb/` 차 안의 127.0.0.1:5555에만 접속하는 ADB 클라이언트
- `probe/` shell 권한으로 잠깐 실행되고 끝나는 보조 프로그램(통신 포트를 열지 않음)
- `report/` 진단 순서, 보고서, 저장
- `ui/` 화면

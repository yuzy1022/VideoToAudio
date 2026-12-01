# 미디어 편집기 (VideoToAudio)

영상·오디오를 자르고 붙이고 태그를 편집하며, 영상에서 소리를 뽑아내는 안드로이드 앱입니다.
Kotlin + Jetpack Compose, 최소 Android 8.0 (API 26).

## 화면 구성
첫 화면에 **미디어 편집 / 변환 / 라이브러리** 세 메뉴가 있고, 오른쪽 위 톱니바퀴에서 설정을 엽니다.
편집·변환에서 파일을 고를 때는 **라이브러리에서 선택** 또는 **파일 직접 선택**을 고릅니다.

| 메뉴 | 기능 |
|---|---|
| **편집 › 자르기** | 영상·오디오 구간 선택(슬라이더, 시간 직접 입력 `1:05:30.5`, 현재 위치로 지정, ±0.1/±1초), 영상 미리보기, "선택 구간 남기기" / "선택 구간 삭제 후 앞뒤 잇기". 오디오는 M4A·MP3·FLAC·WAV, 영상은 MP4(H.264·AAC)로 저장 |
| **편집 › 붙이기** | 영상끼리 또는 오디오끼리 순서대로 이어 붙이기. 화면 크기·회전이 다른 영상은 첫 영상 크기에 맞춰 비율 유지(검은 여백), 소리 없는 영상은 무음으로 채움 |
| **편집 › 태그 편집** | 오디오(MP3·M4A·FLAC·OGG·WAV): 제목·아티스트·앨범·장르·연도·트랙·가사·커버 등. 영상(MP4·M4V·MOV): 제목·아티스트·앨범·장르·연도·설명·커버(영상 장면을 커버로 지정 가능) |
| **변환** | 영상 → 오디오. M4A/MP3/FLAC/WAV, 비트레이트 선택, 여러 구간을 골라 하나로 이어 추출, 프레임을 커버로 삽입 |
| **라이브러리** | 최근 작업한 파일 + 직접 추가한 파일 + 기본 저장 폴더의 파일. **파일을 복사하지 않고 위치만 기억**하므로 앱 저장공간을 차지하지 않음. 재생, 자르기, 태그 편집, 변환, 공유, 이름 변경, 목록에서 빼기, 파일 삭제 |
| **설정** | 저장 위치: **기본 저장 폴더에 자동 저장** / **매번 지정**. 편집 결과: **새 파일로 저장** / **원본 덮어쓰기** / **매번 지정** |

작업 결과는 항상 기기에 저장됩니다 (기본 폴더 또는 그때 고른 위치). 1.x 버전에서 앱 안에 보관하던 파일이 있으면 라이브러리에서 기기 폴더로 옮길 수 있습니다.

## 구조
- `media/MediaProcessor.kt` — Media3 Transformer로 오디오 추출·자르기·붙이기, 영상 자르기·붙이기(`editVideo`)
- `media/AudioEncoders.kt` — MP3/FLAC/WAV 변환: MediaCodec 디코딩 → PCM → LAME(MP3) / 안드로이드 FLAC 인코더 / WAV 작성
- `cpp/` — LAME 3.100 공식 소스(LGPL, `cpp/lame/COPYING`)와 JNI 브리지
- `data/TagManager.kt` — jaudiotagger로 태그·커버 읽기/쓰기 (영상은 MP4 태그 리더/라이터 직접 사용)
- `data/Mp4OffsetFixer.kt` — 태그 저장으로 mdat 이 밀릴 때 jaudiotagger 가 갱신하지 않는 청크 오프셋(co64 등)을 트랙별로 보정
- `data/MediaLibrary.kt` — 라이브러리 목록(URI만 `files/library.json` 에 기록) + 기본 폴더 파일 조회
- `data/MediaFiles.kt` — 기기 파일 복사·덮어쓰기·폴더에 저장 등
- `data/AppSettings.kt` — 저장 위치·편집 저장 방법 설정
- `ui/*` — Compose 화면

## 빌드
```bash
./gradlew assembleDebug        # app/build/outputs/apk/debug/app-debug.apk
./gradlew assembleRelease      # 디버그 키로 서명됨 — 배포 시 자체 keystore로 교체
./gradlew connectedDebugAndroidTest   # 기기/에뮬레이터에서 변환·태그·자르기·붙이기·영상 편집 테스트
```

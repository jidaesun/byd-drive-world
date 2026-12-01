# 롯데하이마트 율량점 구독존 안내 페이지

덕천점 구독존 페이지(deokcheon-subzone-guide)를 그대로 가져와 율량점 정보로 바꾼 정적 페이지입니다.
Vercel에서 Root Directory를 `himart-yullyang`로 지정하면 빌드 없이 배포됩니다.

## 배포 전에 바꿀 값 (index.html에서 찾아 바꾸기)
| 찾을 값 | 바꿀 내용 |
|---|---|
| `https://pf.kakao.com/_YULLYANG/chat` | 율량점 카카오톡 채널 채팅 주소 (5곳) |
| `https://m.booking.naver.com/booking/6/bizes/YULLYANG` | 율량점 네이버 예약 주소 (6곳) |
| `https://YULLYANG-SITE.vercel.app/` | 배포 후 실제 주소 (canonical, og:url, og:image) |
| `매장 문의 (043-218-6677)` | 실제 영업시간 |

## 내용 확인 필요 (덕천점 기준 문구)
- 상단 띠/01 섹션의 12월 행사(갤럭시 S26 0원, 정수기 행사)
- 인기 모델·구독료·구좌 수, 정수기 쿠쿠 전용 모델 30만 원
- 중고폰 매입 최대 94만 원(덕천점 안내 기준이었음)
- 가전수리 올케어 "자세히 보기" 버튼 → 현재 카톡 문의로 연결

카톡 공유 미리보기 이미지는 `og.png` (원본: `og-src.html`, 브라우저로 열어 1200×630 캡처).

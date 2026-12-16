# 율량 구독 상담소 · 롯데하이마트 율량점

정적 페이지(빌드 없음). Render Static Site: Root Directory `himart-yullyang`, Build Command `echo ok`, Publish Directory `.`

## 고칠 곳 (index.html 아래쪽 `<script>` 맨 위)
- `KAKAO` : 카톡 채널 채팅 주소
- `MODELS` : 구독 모델 목록 (품목 탭 · 판매 1위 · 월 구독료 · 구좌 · 제휴카드 금액 · 관리 서비스). 이미지는 `img/` 폴더에 넣고 파일명만 적기
- `WATER` : 정수기 표
- 배포 주소가 `https://yullyang-subzone-guide.onrender.com` 이 아니면 `<head>`의 canonical·og 주소 3곳 교체

공유 미리보기 이미지 `og.png`는 `og-src.html`을 1200×630으로 캡처한 것.

## 2027 첫 세일 페이지 (`sale/`)
- 주소: https://yullyang-subzone-guide.onrender.com/sale/
- 매장 정보는 `sale/index.html` 아래쪽 `SHOP`, 하루 구독료는 `DAY`, 입주 단지는 `APT`, 행사 기간은 `EV`
- 행사가 끝나면(2027-01-11 20:00) 세일 탭은 자동으로 숨겨짐
- 구독상담소 첫 화면의 세일 배너와 메뉴는 `index.html`의 `data-sale`. 행사 종료 후 자동으로 숨겨짐

# Demo capture (live ops map → GIF)

README 히어로용 `docs/demo/live-dispatch.gif` + `dispatch.png` 를 생성한다 (Playwright headless Chromium).

## 재생성
1. 앱 실행 (라이브 권장): `docker compose up -d` 후
   `TOPIS_ENABLED=true TOPIS_KEY=<.env값> java -Xmx3g -jar build/libs/dispatch-0.0.1-SNAPSHOT.jar`
2. `npm i playwright gifenc pngjs`
3. `npx playwright install chromium`  (또는 `PLAYWRIGHT_BROWSERS_PATH`에 설치)
4. `PLAYWRIGHT_BROWSERS_PATH=<browsers> node capture.js`

흐름: 랜덤 25곳 선택 → 차량 4대 배차(jsprit CVRP) → 라이브 시뮬 시작 → 경로 렌더 대기 →
배경 점 흐리게 + 경로에 맞춰 줌 → 14프레임(500ms) GIF 인코딩(gifenc, ffmpeg 불필요).

`replan.js` = P3b 재배차 데모(`docs/demo/replan.gif` + `replan.png`): 시뮬 운행 중 `#btn-order` 클릭
→ 펄스+"재배차 중"(시계 동결, 3프레임) → `#result`에 🆕 뜰 때까지 대기 → 리드로+✓ 이후 10프레임.

> 헤드리스 WebGL은 `--use-angle=swiftshader` 등으로 렌더. 스크립트 내 경로는 절대경로 하드코딩 — 환경 다르면 수정.

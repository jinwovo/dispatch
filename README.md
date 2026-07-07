# dispatch

> 실시간 **라스트마일 배차 + 경로 최적화** 관제 시스템 — 한국 공공데이터(실도로·상권) 위에서 돌아가는 차량경로문제(VRP) 엔진.

![dispatch — 실시간 다차량 배차 라이브 관제맵 (서울)](docs/demo/live-dispatch.gif)

> 🟦🟩🟧 차량별 최적 경로 · 🚚 실시간 이동(SSE) · 출발 시각별 교통 반영(TDVRP) · 서울 TOPIS 실시간 + 표준노드링크

[![ci](https://github.com/jinwovo/dispatch/actions/workflows/ci.yml/badge.svg)](https://github.com/jinwovo/dispatch/actions/workflows/ci.yml)
&nbsp;·&nbsp; Java 21 · Spring Boot 4.1 · PostGIS · jsprit · GraphHopper

---

## 문제 (Problem)

택배/배달 사업자는 매 순간 **"지금 들어온 주문들을, 보유 차량에, 용량·근무시간을 지키면서, 총 주행거리를 최소로"** 배차해야 한다.
이건 고전적 **CVRPTW**(Capacitated Vehicle Routing Problem with Time Windows) — NP-hard 조합최적화 문제다. 게다가 주문은 *실시간으로 계속 들어오므로*, 한 번 푼 해를 **재최적화**해야 한다.

`dispatch`는 이 문제를 **실제 서울 도로망과 실제 상권 좌표** 위에서 풀고, 차량이 경로를 따라 움직이는 모습을 **라이브 관제맵**으로 보여준다.

## 설계 (Design)

```mermaid
flowchart LR
    subgraph data["공공데이터 (data.go.kr)"]
        S["상권 점포좌표<br/>(배송지 시드)"]
        R["도로망 (OSM)"]
    end
    S --> PG[("PostGIS<br/>geography + GIST")]
    G["수요 생성기<br/>(피크·클러스터)"] -- 주문 스트림 --> D
    subgraph core["최적화 코어"]
        D["디스패처"] --> V["jsprit<br/>CVRPTW solver"]
        V -- 거리/시간 매트릭스 --> H["GraphHopper<br/>(실도로, 임베디드)"]
        R --> H
    end
    PG --> D
    D -- 배차/경로 --> SSE["SSE / WebSocket"]
    SSE --> UI["라이브 관제맵<br/>(Next.js + MapLibre)"]
```

**핵심 근육:** 단순 CRUD가 아니라 *조합최적화 엔진*이 심장. 주문이 실시간으로 들어오면 → 삽입 휴리스틱으로 즉시 배차 → 주기적 전체 재최적화 → 맵에서 경로가 다시 그려진다.

## 검증 (Verification)
> 말이 아니라 실행으로 증명 — 채워지는 중 (로드맵 참고)

- [x] 멀티스톱 최적화 — 2-opt(실도로 시간행렬): 10스톱 2.1s, 무작위 순서 대비 **−23.6%** 단축
- [x] 시간 의존(TDVRP) — 동일 12곳: 14시 출발 58분 vs 18시(러시) 79분(**+21분**), 출발시각 따라 최적 순서 변경
- [x] 실시간 블렌딩 — 표준노드링크 서울 63,301링크 로드(621 그리드셀), TOPIS `prcs_spd` 프리페치 적중 → 라이브+과거 블렌딩 engaged
- [x] 멀티차량 CVRP — jsprit: 20곳→4대(용량6) 4.8s, 미배정 0, 차량별 경로 분리
- [x] 시간창 (CVRPTW) — 배송지별 배송 마감(express 35분/standard 3h)을 jsprit hard time window로 보장, 12곳 0 지연·0 미배정 (마감 빡빡/배송지 분산 시 미배정으로 신호) · UI 토글 + 지연 정류장 빨간 표시
- [x] 라이브 관제맵 — 서버 시뮬 틱(400ms)+SSE, 차량이 경로 따라 이동(8 events/3s, 위치 보간)
- [x] 실시간 재배차 (동적 VRP) — 운행 중 신규 주문 → 차량 **현재 위치**를 시작점으로 미방문만 재최적화(멀티스타트 jsprit): 미방문 2곳+신규 0.73s / 20곳 3.2s 재배차, 방문완료 ✓ 유지, 잔여 없는 차량은 데포 복귀, 전 클라이언트 SSE `replan` 푸시
- [x] 실도로 매트릭스 기반 ETA vs 직선거리 비교 — 데포→시청 도로 9.44km(8.9분) > 직선 8.78km
- [x] 부하테스트 (k6) — 읽기 1,343 req/s(p95 47ms), 솔버 p95 3.56s, 동시성 병목 발견·수정(parallelStream→순차)
- [x] 라이브 관제맵 데모 GIF — Playwright headless 캡처(`docs/demo/live-dispatch.gif`, 14프레임, ~1.8MB)

## 실시간 재배차 (동적 VRP)

![운행 중 신규 주문 → 미방문 재배차](docs/demo/replan.gif)

운행 중 새 주문이 들어오면(🆕 버튼 또는 지도에서 점포 클릭) 서버가 ① 시뮬 시계를 잠깐 멈추고 ② 차량별 방문/미방문을 폴리라인 진행거리로 분리한 뒤 ③ 각 차량의 **현재 위치**를 출발점으로 미방문+신규 주문을 재최적화한다(jsprit 멀티스타트, 교통은 *현재 시각* 기준 — 아침에 짠 계획과 러시아워 재배차는 다르게 풀린다). 새 경로는 SSE `replan` 이벤트로 모든 클라이언트에 푸시 — 방문완료 정류장은 ✓로 남고, 잔여가 없어진 차량은 데포로 복귀하며, 데포 대기 차량도 재배차 후보에 포함된다.

## 성능 (부하테스트, k6)

![k6 부하테스트 결과](docs/demo/loadtest.png)

- **읽기(공간 KNN `<->`):** **1,343 req/s** · p95 **47ms** @ 40 VU (PostGIS GiST, 0% 실패)
- **최적화(TDVRP 솔버):** p95 **3.56s** @ 4 VU — CPU-bound(N² 실도로 행렬 + 2-opt), 0% 실패
- 🔧 부하테스트로 **`parallelStream` 공용 ForkJoinPool 경합** 발견 → 요청당 순차 행렬로 전환: 동시 최적화 *100% 타임아웃 → 0% 실패*
- 커스텀 메트릭 `dispatch_optimize_seconds`·`dispatch_stops`·`dispatch_vehicles` → `/actuator/prometheus`

## 관측 (Grafana)

![Grafana 대시보드](docs/demo/grafana.png)

`docker compose up -d prometheus grafana` → Prometheus(9091)가 앱 `/actuator/prometheus`를 스크랩, Grafana(3003)에 대시보드 **자동 프로비저닝**(`ops/`). 패널: 최적화 처리량·지연(커스텀 메트릭), HTTP 요청률·**p95**(히스토그램 버킷), JVM Heap. *익명 접속(read-only)이라 바로 열람 가능.*

## 스택 (Stack)

| 영역 | 기술 |
|---|---|
| 언어/프레임워크 | Java 21 · Spring Boot 4.1 (Jackson 3) · Gradle |
| 공간 DB | PostgreSQL 16 + **PostGIS** (`geography(Point,4326)` + GIST) · Flyway |
| 최적화 | 단일=**2-opt TDVRP**(시간 의존) · 다차량=**jsprit CVRPTW**(용량+시간창) · 실도로 시간행렬 (ADR-0002) |
| 라우팅 | **GraphHopper** (임베디드, OSM 남한 extract) |
| 실시간 | SSE / WebSocket |
| 프론트 | Next.js + MapLibre GL |
| 관측 | Micrometer + `/actuator/prometheus` · **Prometheus + Grafana**(프로비저닝 대시보드) |
| 테스트 | Testcontainers(`@ServiceConnection`, PostGIS) |

### 데이터 출처
- **배송지(점포):** OpenStreetMap POI — Overpass API로 서울 강남·서초 실제 점포 **1000개** 수확(편의점/식당/카페/마트) → `src/main/resources/seed/seoul-pois.json`. © OpenStreetMap contributors, **ODbL**.
- **도로망:** OpenStreetMap 남한 extract([Geofabrik](https://download.geofabrik.de/asia/south-korea.html)) → GraphHopper 라우팅 (P1b)
- **실시간 교통:** [서울 TOPIS 실시간 도로소통](https://www.data.go.kr/data/15058364/openapi.do)(`prcs_spd`) + [국토부 표준노드링크](https://www.data.go.kr/data/15025526/fileData.do)(링크↔좌표, 서울 63,301링크) → 시간 의존 최적화 라이브 가중. *키는 `.env`(gitignored), 링크 마스터 재생성: `tools/seoul-links/convert.js`*
- **시간대 패턴:** 서울 구별·시간대별 통행속도 통계 → 미래 교통 예측 (`SeoulHistoricalTraffic`)
- **수요 분포(계획):** [서울 생활물류 데이터](https://data.seoul.go.kr/dataVisual/seoul/SeoulConsumerLogistics.do) / 물동량 통계로 시간대 피크 모델링 (P3) · [소상공인 상가(상권)정보](https://www.data.go.kr/data/15012005/openapi.do)로 점포 보강 가능

> ⚠️ **정직성 노트:** 배송 '주문' 자체는 실시간 공개데이터가 없어, 실제 점포 좌표 + 물동량 분포로 **현실적 수요를 생성**한다. 지리·도로·점포는 100% 실데이터(OSM).

## Quickstart

```bash
# 1) 인프라 (PostGIS)
docker compose up -d

# 2) 앱 (포트 8100)
./gradlew bootRun

# 3) 헬스체크
curl http://localhost:8100/actuator/health
```

## 로드맵

- [x] **P0** 스캐폴드 — Boot 4.1, PostGIS, Flyway, Testcontainers, CI, ADR
- [~] **P1** 데이터+지도
  - [x] **P1a** 실데이터 적재 — OSM 서울 점포 **1000개**(Overpass/ODbL) → PostGIS, GeoJSON + 공간 KNN(`<->` GiST) API, 정적 MapLibre 지도(`/`)
  - [x] **P1b** GraphHopper 실도로 라우팅 — 임베디드(OSM 남한), 거리/시간/경로 LineString, 지도에서 점포 클릭→데포 경로 · *검증: 데포→시청 도로 9.44km > 직선 8.78km*
  - [ ] (P1c Next.js 대시보드는 P3 라이브 관제맵으로 통합)
- [x] **P2** 멀티스톱 최적화 ⭐
  - [x] **P2a** 단일차량 다중배송 — 점 선택→실도로 시간행렬→**2-opt** 최적순서/경로, 순서번호·총거리·시간·개선율 *(검증: 10스톱 2.1s, 무작위 대비 −23.6%)*
  - [x] **P2b** 시간 의존 최적화(TDVRP) — 서울 구별·시간대별 혼잡 모델 + **스케줄 인지 2-opt**(각 구간을 도착 예정 시각의 교통량으로 평가) + 출발시각 슬라이더 *(검증: 동일 12곳 14시→58분 vs 18시→79분, 출발시각 따라 최적 순서 변함)* · **실시간 TOPIS 블렌딩 완료** — 표준노드링크 서울 63,301링크 마스터 + 최근접 모니터링 링크의 현재속도(`prcs_spd`)를 단기(≤60분) 가중. ITS 키 오면 같은 마스터에 얹기
  - [x] **P2c** 멀티차량 배차 (CVRP, **jsprit**) — N대에 용량 제약 배분, 차량별 색상 경로 + 차량 수 슬라이더 *(검증: 20곳/4대 4.8s, 용량6 준수, makespan 37.7분, 미배정 0)*
  - [x] **P2d** 시간창 (CVRPTW) — 배송지별 배송 마감(express/standard)을 jsprit hard time window로 보장, UI 토글 + 지연 정류장 빨간 표시 *(검증: 12곳 마감 준수, 0 지연/0 미배정)*
- [x] **P3** 라이브 관제맵
  - [x] **P3a** 차량 이동 시뮬 — 서버 틱 루프(400ms) + **SSE** → 🚚 차량이 경로 따라 실시간 이동(폴리라인 보간), 차량별 색상, 시뮬 시계 *(검증: SSE 8 events/3s, 위치·pct 증가)*
  - [x] **P3b** 실시간 재배차 — 운행 중 새 주문 → 차량 현재 위치 기준 미방문 재최적화(멀티스타트 jsprit), SSE `replan` 푸시 + 방문완료 ✓ 유지 *(검증: 미방문 2곳+신규 0.73s / 20곳 3.2s, 미배정 0, 잔여 없는 차량 데포 복귀)*
- [x] **P4** 폴리시 — [x] 데모 GIF · [x] Micrometer 메트릭 · [x] k6 부하테스트(읽기 1,343 req/s·솔버 p95 3.56s) · [x] Prometheus+Grafana 대시보드

## ADR
- [ADR-0001 — 아키텍처 결정 기록 시작 & 스택](docs/adr/0001-record-architecture-decisions.md)
- [ADR-0002 — VRP 엔진: jsprit (vs OR-Tools)](docs/adr/0002-vrp-engine.md)

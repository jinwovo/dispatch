# Load test (k6)

`docs/demo/loadtest.png` 의 근거. 솔버 순수 측정을 위해 **TOPIS off**로 앱 실행 후 돌린다.

## 실행
1. `docker compose up -d` + `java -jar build/libs/dispatch-0.0.1-SNAPSHOT.jar` (TOPIS_ENABLED 미설정)
2. `k6 run reads.js`      — `/api/delivery-points/near` (PostGIS GiST KNN), VU 5→40
3. `k6 run optimize.js`   — `/api/optimize` (TDVRP 솔버), VU 1→4 (CPU-bound)

## 결과 (단일 인스턴스)
| 경로 | 처리량 | p95 | 실패 |
|---|---|---|---|
| 읽기(near) | 1,343 req/s @40VU | 47ms | 0% |
| 최적화(optimize) | 1.18 req/s @4VU | 3.56s | 0% |

> 부하테스트로 `parallelStream`(공용 ForkJoinPool) 경합 발견 → 요청당 순차 행렬로 전환
> (동시 최적화 100% 타임아웃 → 0% 실패). 카드 이미지: `node ../capture/shot.js ../capture/loadtest.html ../../docs/demo/loadtest.png .wrap`

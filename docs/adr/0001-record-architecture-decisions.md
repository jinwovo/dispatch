# ADR-0001 — 아키텍처 결정 기록(ADR) 시작 & 기본 스택

- 상태: Accepted
- 날짜: 2026-06-24

## 맥락
`dispatch`는 포트폴리오 5번째 프로젝트로, 기존 4개(realtime-messaging / order-payment / social-feed / platform)와 recall 과 **포트·컨테이너·주제가 겹치지 않게** 설계한다. 새로 증명하려는 근육은 **공간 데이터 + 조합최적화(VRP) + 실시간 재최적화**다.

## 결정
- **언어/프레임워크:** Java 21 · Spring Boot 4.1.0 (Jackson 3 — `tools.jackson.*`) · Gradle(Groovy, wrapper)
- **그룹/패키지:** `com.portfolio` / `com.portfolio.dispatch`
- **DB:** PostgreSQL 16 + **PostGIS**(`postgis/postgis:16-3.4`) — 공간 인덱스(GIST)와 `geography` 타입 필요. Flyway 로 스키마 소유(`ddl-auto: none`), `open-in-view: false`.
- **PK 전략:** **대리키 UUID** 만 사용. `@IdClass` 복합키 금지 (Hibernate 7 / Boot 4.1 SessionFactory 부트스트랩 무한루프 이슈).
- **관측:** Micrometer + `/actuator/prometheus`.
- **테스트:** Testcontainers(`@ServiceConnection`) — 단, PostGIS 이미지로 `CREATE EXTENSION postgis` 동작 보장.
- **포트(레지스트리 할당):** 앱 8100 · PostGIS 5434 · 프론트 3002 · Prometheus 9091 · Grafana 3003.
- **컨테이너 prefix:** `disp-`.

## 결과
신규 자원이 기존 포트폴리오와 충돌하지 않고, 공통 컨벤션(Flyway·Testcontainers·멀티스테이지 Dockerfile·GitHub Actions·README 포맷)을 그대로 재사용한다.

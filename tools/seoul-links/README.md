# Seoul link master (표준노드링크 → seoul-links.json)

라이브 교통(`TopisLiveTrafficSource`)이 쓰는 **link_id ↔ 좌표** 매핑 생성 스크립트.
서울 TOPIS 실시간 도로소통(TrafficInfo)은 link_id별로만 속도를 주므로, 배송지 위치를
링크에 매칭하려면 이 마스터가 필요하다.

## 재생성
1. [국토부 표준노드링크](https://www.data.go.kr/data/15025526/fileData.do) zip 다운로드 (월별 갱신)
2. 압축 풀어 `MOCT_LINK.shp/.dbf/.shx/.prj` 를 `data/nodelink/extracted/` 에 둔다
3. `npm i shapefile proj4 --prefix data/nodelink`
4. `node tools/seoul-links/convert.js`  → `data/nodelink/seoul-links.json`

## 동작
- 서울만 추출: `LINK_ID` 앞 3자리 ∈ 100~124 (자치구 코드)
- 좌표계 **EPSG:5186**(ITRF2000 Central Belt) → **WGS84** (proj4)
- 링크 라인스트링의 중심좌표 계산 → `{ id, lat, lng, rank }`
- 결과: 서울 ~63,301 링크. (전국 ~155만 중)

> `data/`, `node_modules/` 는 gitignored. 스크립트 내 경로는 절대경로(C:\workspace\16_projectC\...)로 하드코딩됨 — 환경 다르면 수정.

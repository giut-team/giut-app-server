-- MySQL 8.4 수동 적용용. 대상 스키마를 선택한 뒤 실행한다.
-- 포트폴리오 사진을 최대 3장의 URL 배열(image_urls)로 바꾸고, 관련 링크 URL 배열(links)을 추가한다.
--
-- 적용 순서: 이 SQL을 먼저 적용한 뒤 새 서버를 배포한다.
--   dev DB는 dev 머지 전에, 운영 DB는 main 머지 전에 적용한다.
--   새 서버는 image_url을 쓰지 않으므로, NOT NULL이 남아 있으면 포트폴리오 등록이 실패한다.
--   예전 서버가 도는 동안 먼저 적용해도 등록·조회는 계속 된다.
--
-- 적용 뒤 배포 전까지 예전 서버로 등록한 항목은 image_urls가 빈 배열로 남는다.
-- 배포 직후 아래 보정 쿼리를 한 번 더 실행해 그 사이 등록된 사진을 옮긴다.
--   UPDATE portfolio_items SET image_urls = JSON_ARRAY(image_url)
--   WHERE image_url IS NOT NULL AND JSON_LENGTH(image_urls) = 0;
--
-- image_url 컬럼은 예전 서버로 되돌릴 때를 대비해 지우지 않고 NULL만 허용한다.
ALTER TABLE portfolio_items
    ADD COLUMN image_urls JSON NOT NULL DEFAULT (JSON_ARRAY()) AFTER image_url,
    ADD COLUMN links JSON NOT NULL DEFAULT (JSON_ARRAY()) AFTER image_urls,
    MODIFY COLUMN image_url VARCHAR(2048) NULL;

UPDATE portfolio_items
SET image_urls = JSON_ARRAY(image_url)
WHERE image_url IS NOT NULL;

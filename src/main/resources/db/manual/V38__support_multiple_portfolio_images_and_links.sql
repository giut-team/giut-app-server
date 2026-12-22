-- MySQL 8.4 수동 적용용. 대상 스키마를 선택한 뒤 실행한다.
-- 포트폴리오 사진을 최대 3장의 URL 배열(image_urls)로 바꾸고, 관련 링크 URL 배열(links)을 추가한다.
--
-- 적용 전 구버전·신버전의 포트폴리오 쓰기를 중지한다. 절차는 docs/schema-rollout.md 참고.
-- 컬럼 추가와 백필을 한 번 적용한 뒤 신버전 쓰기를 허용한다.
-- 이미 적용된 환경에서는 이 파일을 다시 실행하지 않는다.
-- 구버전 롤백 기간에는 image_url을 남겨둔다.
ALTER TABLE portfolio_items
    ADD COLUMN image_urls JSON NOT NULL DEFAULT (JSON_ARRAY()) AFTER image_url,
    ADD COLUMN links JSON NOT NULL DEFAULT (JSON_ARRAY()) AFTER image_urls,
    MODIFY COLUMN image_url VARCHAR(2048) NULL;

UPDATE portfolio_items
SET image_urls = JSON_ARRAY(image_url)
WHERE image_url IS NOT NULL;

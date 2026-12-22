-- 수동 적용용(MySQL 8.4 기준). 대상 DB·백업을 확인하고 적용한다. 자동 실행하지 않는다.
-- 공모전 마감일을 선택 입력으로 바꾸면서, 마감일이 없는 공모전을 "마감되지 않음"으로 판정하고 마감순 맨 뒤에 두는
-- 생성 컬럼과 인덱스를 추가한다. 운영은 ddl-auto=update라 서버가 시작할 때 같은 변경을 직접 하므로,
-- 시작이 늦어지지 않게 배포 전에 적용한다. 컬럼과 인덱스가 이미 있으면 서버는 다시 만들지 않는다.

-- 1) 마감 판정·마감순 정렬용 생성 컬럼. 마감일이 없으면 상시 모집(9999-12-31)보다 늦은 값이 된다.
--    VIRTUAL이라 테이블을 다시 쓰지 않고, 값은 아래 인덱스에만 저장된다.
ALTER TABLE competitions ADD COLUMN deadline_sort_at DATETIME(6)
    GENERATED ALWAYS AS (COALESCE(application_end_at, TIMESTAMP '9999-12-31 23:59:59.999999')) VIRTUAL;

-- 2) 공개 목록 마감순(ORDER BY deadline_sort_at, id DESC).
ALTER TABLE competitions ADD INDEX idx_competitions_status_deadline_sort_id
    (publication_status, deadline_sort_at, id DESC);

-- 3) 카테고리 + 마감순. V35의 idx_competitions_status_category_app_end_at_id를 대신한다.
ALTER TABLE competitions ADD INDEX idx_competitions_status_category_deadline_sort_id
    (publication_status, category, deadline_sort_at, id DESC);

-- 확인: 아래 실행 계획에 "Sort:"가 없고 위 인덱스 이름이 나와야 한다. 서비스처럼 모든 컬럼을 조회한다.
--   id만 조회하면 카테고리 인덱스만으로 답할 수 있어 옵티마이저가 그쪽을 고르고 "Sort:"가 나올 수 있다.
-- EXPLAIN FORMAT=TREE SELECT * FROM competitions WHERE publication_status = 'PUBLISHED' AND deadline_sort_at > NOW(6)
--   ORDER BY deadline_sort_at, id DESC LIMIT 11;
-- EXPLAIN FORMAT=TREE SELECT * FROM competitions WHERE publication_status = 'PUBLISHED' AND category = 'ETC'
--   AND deadline_sort_at > NOW(6) ORDER BY deadline_sort_at, id DESC LIMIT 11;

-- 4) 3)을 적용하고 배포가 끝나면 예전 카테고리 인덱스는 쓰이지 않는다. 실행 계획을 확인한 뒤 따로 지운다.
-- ALTER TABLE competitions DROP INDEX idx_competitions_status_category_app_end_at_id;

-- 복구: 이전 서버로 되돌려도 컬럼과 인덱스는 쓰이지 않을 뿐 서버는 그대로 뜬다. DROP은 별도 승인 없이 하지 않는다.
--   다만 이전 서버는 application_end_at > now로 거르므로, 마감일 없는 PUBLISHED 공모전이 공개 목록(상태 필터 포함)·
--   Top5·마감 임박에서 빠진다. 상세는 200(모집 중)으로 열리고, 관리자 수정은 마감일을 넣어야 저장된다(400).
--   롤백 중 이 차이는 허용한다. 롤백 전에 영향 건수를 확인한다.
-- SELECT COUNT(*) FROM competitions WHERE publication_status = 'PUBLISHED' AND application_end_at IS NULL;

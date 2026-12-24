-- 수동 적용용(MySQL 8.4 기준). 대상 DB·백업을 확인하고 서버 배포 전에 적용한다. 자동 실행하지 않는다.
-- 공모전 참가 형태(INDIVIDUAL·TEAM·BOTH)를 저장한다. is_team으로는 개인과 팀이 모두 가능한 공모전을 표현할 수 없다.
-- 값이 NULL이면 참가 형태가 확인되지 않은 공모전이다.

-- 1) 컬럼 추가. 이미 있으면 건너뛴다(운영은 ddl-auto=update라 서버가 먼저 시작하면 직접 추가한다).
ALTER TABLE competitions ADD COLUMN participation_type VARCHAR(20) NULL;

-- 2) 기존 값 옮기기. is_team = TRUE는 팀 신청이 된다는 뜻이고 개인 신청 여부는 알 수 없어 TEAM으로 둔다.
--    이전 서버는 배포가 끝날 때까지 is_team에만 저장하므로, 배포 뒤 이 UPDATE를 한 번 더 실행한다.
--    비어 있는 행만 바꾸므로 여러 번 실행해도 관리자가 고친 값은 그대로다.
UPDATE competitions
SET participation_type = CASE WHEN is_team THEN 'TEAM' ELSE 'INDIVIDUAL' END
WHERE participation_type IS NULL AND is_team IS NOT NULL;

-- 확인: 0건이어야 한다.
-- SELECT COUNT(*) FROM competitions WHERE participation_type IS NULL AND is_team IS NOT NULL;

-- 복구: 이전 서버는 participation_type을 쓰지 않으므로 그대로 뜬다. 새 서버가 저장한 건은 is_team이 비어 있으므로 아래로 채운다.
-- UPDATE competitions SET is_team = (participation_type <> 'INDIVIDUAL') WHERE participation_type IS NOT NULL;
-- is_team 컬럼은 지우지 않는다. DROP은 별도 승인 없이 하지 않는다.

-- 공모전은 CONTEST, 경진대회는 COMPETITION으로 바꾼다. 지금까지는 반대로 저장했다.
-- 두 번 바꾸면 원래대로 돌아가므로, 컬럼 기본값이 이미 CONTEST(공모전)면 바꾸지 않는다.
SET @activity_codes_swapped = EXISTS (
    SELECT 1 FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'competitions'
      AND COLUMN_NAME = 'activity_type'
      AND COLUMN_DEFAULT = 'CONTEST'
);

UPDATE competitions
SET activity_type = CASE activity_type WHEN 'COMPETITION' THEN 'CONTEST' ELSE 'COMPETITION' END
WHERE activity_type IN ('COMPETITION', 'CONTEST')
  AND NOT @activity_codes_swapped;

ALTER TABLE competitions ALTER COLUMN activity_type SET DEFAULT 'CONTEST';

-- 암호화한 이메일은 원문보다 길어 255자를 넘을 수 있다. 이미 512자인 DB에 다시 실행해도 그대로다.
ALTER TABLE users MODIFY COLUMN email VARCHAR(512) NOT NULL;

package com.giut.server.upload.service;

import org.springframework.boot.test.context.SpringBootTest;

/** CI에서 항상 실행되는 H2 버전. 실제 MySQL 조회는 {@link UsedImageReaderMySqlTest}에서 확인한다. */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:giut_used_image;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa", "spring.datasource.password=",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.jpa.database-platform=org.hibernate.dialect.H2Dialect",
        "spring.jpa.hibernate.ddl-auto=create-drop", "spring.flyway.enabled=false",
        "jwt.secret=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
        "DISCORD_ALERT_WEBHOOK_URL=", "DISCORD_SLOW_API_WEBHOOK_URL=",
        "app.upload.cleanup.mode=off"
})
class UsedImageReaderPersistenceTest extends UsedImageReaderScenarios {
}

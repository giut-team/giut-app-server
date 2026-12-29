package com.giut.server.global.architecture;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import jakarta.persistence.Entity;
import org.junit.jupiter.api.Test;
import org.springframework.data.repository.Repository;
import org.springframework.stereotype.Controller;
import org.springframework.stereotype.Service;

import static com.tngtech.archunit.core.domain.JavaClass.Predicates.assignableTo;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAPackage;
import static com.tngtech.archunit.core.domain.properties.CanBeAnnotated.Predicates.metaAnnotatedWith;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

class LayerDependencyTest {

    private static final String ROOT = "com.giut.server";

    private static final JavaClasses CLASSES = new ClassFileImporter()
            .withImportOption(new ImportOption.DoNotIncludeTests())
            .importPackages(ROOT);

    // 다른 패키지에 둔 클래스도 빠지지 않게 패키지와 애너테이션·타입을 함께 본다. DTO는 표시가 없어 패키지만 본다.
    private static final DescribedPredicate<JavaClass> CONTROLLER =
            layer("controller").or(metaAnnotatedWith(Controller.class)).as("컨트롤러");
    private static final DescribedPredicate<JavaClass> SERVICE =
            layer("service").or(metaAnnotatedWith(Service.class)).as("서비스");
    private static final DescribedPredicate<JavaClass> REPOSITORY =
            layer("repository").or(assignableTo(Repository.class)).as("저장소");
    private static final DescribedPredicate<JavaClass> ENTITY =
            layer("entity").or(metaAnnotatedWith(Entity.class)).as("엔티티");
    private static final DescribedPredicate<JavaClass> DTO = layer("dto").as("DTO");

    @Test
    void controllersDoNotDependOnRepositories() {
        noClasses().that(CONTROLLER).should().dependOnClassesThat(REPOSITORY)
                .because("컨트롤러는 서비스를 거쳐 데이터를 읽고 써야 한다")
                .check(CLASSES);
    }

    @Test
    void servicesDoNotDependOnControllers() {
        noClasses().that(SERVICE).should().dependOnClassesThat(CONTROLLER)
                .because("서비스는 어떤 API가 자신을 부르는지 몰라야 한다")
                .check(CLASSES);
    }

    @Test
    void repositoriesDoNotDependOnUpperLayers() {
        noClasses().that(REPOSITORY).should().dependOnClassesThat(CONTROLLER.or(SERVICE))
                .because("저장소는 데이터를 읽고 쓰기만 하고 업무 규칙은 서비스에 둔다")
                .check(CLASSES);
    }

    @Test
    void entitiesDoNotDependOnOtherLayers() {
        noClasses().that(ENTITY).should().dependOnClassesThat(CONTROLLER.or(SERVICE).or(REPOSITORY).or(DTO))
                .because("API 응답이나 조회 방식이 바뀌어도 엔티티는 그대로여야 한다")
                .check(CLASSES);
    }

    private static DescribedPredicate<JavaClass> layer(String name) {
        return resideInAPackage(ROOT + ".." + name + "..");
    }
}

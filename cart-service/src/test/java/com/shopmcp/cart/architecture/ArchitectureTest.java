package com.shopmcp.cart.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noFields;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noMethods;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.prepost.PreAuthorize;

class ArchitectureTest {

    private static final String BASE_PACKAGE = "com.shopmcp.cart";
    private static final JavaClasses CLASSES = new ClassFileImporter()
            .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
            .importPackages(BASE_PACKAGE);

    @Test
    void controllersDoNotUseRepositoriesOrClients() {
        noClasses().that().resideInAPackage("..controller..")
                .should().dependOnClassesThat().resideInAnyPackage("..repository..", "..client..")
                .check(CLASSES);
    }

    @Test
    void controllersDoNotUseEntities() {
        noClasses().that().resideInAPackage("..controller..")
                .should().dependOnClassesThat().resideInAPackage("..entity..")
                .check(CLASSES);
    }

    @Test
    void onlyRepositoriesTouchFirestore() {
        noClasses().that().resideOutsideOfPackage("..repository..")
                .should().dependOnClassesThat().resideInAPackage("com.google.cloud.firestore..")
                .check(CLASSES);
    }

    @Test
    void onlyClientsTouchWebClient() {
        noClasses().that().resideOutsideOfPackage("..client..")
                .should().dependOnClassesThat()
                .haveFullyQualifiedName("org.springframework.web.reactive.function.client.WebClient")
                .check(CLASSES);
    }

    @Test
    void noFieldInjection() {
        noFields().should().beAnnotatedWith(Autowired.class).check(CLASSES);
    }

    @Test
    void accessIsDecidedByTheGatewayNotByMethodSecurity() {
        noClasses().should().beAnnotatedWith(PreAuthorize.class).check(CLASSES);
        noMethods().should().beAnnotatedWith(PreAuthorize.class).check(CLASSES);
    }

    @Test
    void noControllerIsAdminOnly() {
        noClasses().that().resideInAPackage("..controller..")
                .should().haveSimpleNameStartingWith("Admin")
                .check(CLASSES);
    }
}

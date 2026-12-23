package com.shopmcp.order.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noFields;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noMethods;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.RestController;

class ArchitectureTest {

    private static final String BASE_PACKAGE = "com.shopmcp.order";
    private static final String CONTROLLERS = "..controller..";

    private static JavaClasses classes;

    @BeforeAll
    static void importClasses() {
        classes = new ClassFileImporter()
                .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
                .importPackages(BASE_PACKAGE);
    }

    @Test
    void controllersDoNotReachRepositoriesOrClients() {
        noClasses().that().resideInAPackage(CONTROLLERS)
                .should().dependOnClassesThat().resideInAnyPackage("..repository..", "..client..", "com.google.cloud..")
                .check(classes);
    }

    @Test
    void servicesDoNotUseHttpTypes() {
        noClasses().that().resideInAPackage("..service..")
                .should().dependOnClassesThat().resideInAnyPackage("org.springframework.web..",
                        "org.springframework.http.server..")
                .orShould().dependOnClassesThat().haveFullyQualifiedName("org.springframework.http.ResponseEntity")
                .check(classes);
    }

    @Test
    void onlyRepositoriesTouchFirestore() {
        noClasses().that().resideOutsideOfPackage("..repository..")
                .should().dependOnClassesThat().resideInAPackage("com.google.cloud.firestore..")
                .check(classes);
    }

    @Test
    void onlyClientsUseWebClient() {
        noClasses().that().resideOutsideOfPackage("..client..")
                .should().dependOnClassesThat().resideInAPackage("org.springframework.web.reactive.function.client..")
                .check(classes);
    }

    @Test
    void noFieldInjection() {
        noFields().should().beAnnotatedWith(Autowired.class).check(classes);
    }

    @Test
    void noClassUsesPreAuthorize() {
        noClasses().should().beAnnotatedWith(PreAuthorize.class).check(classes);
    }

    @Test
    void noMethodUsesPreAuthorize() {
        noMethods().should().beAnnotatedWith(PreAuthorize.class).check(classes);
    }

    @Test
    void noControllerIsNamedAfterARole() {
        noClasses().that().areAnnotatedWith(RestController.class)
                .or().haveSimpleNameEndingWith("Controller")
                .should().haveSimpleNameStartingWith("Admin")
                .orShould().haveSimpleNameStartingWith("Vendor")
                .check(classes);
    }
}

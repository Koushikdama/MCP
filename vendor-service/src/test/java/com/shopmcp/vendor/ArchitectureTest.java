package com.shopmcp.vendor;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noFields;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noMethods;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.RestController;

@AnalyzeClasses(packages = "com.shopmcp.vendor", importOptions = ImportOption.DoNotIncludeTests.class)
class ArchitectureTest {

    @ArchTest
    static final ArchRule controllersDoNotUseRepositoriesOrClients = noClasses()
            .that().resideInAPackage("..controller..")
            .should().dependOnClassesThat().resideInAnyPackage("..repository..", "..client..");

    @ArchTest
    static final ArchRule noFieldInjection = noFields()
            .should().beAnnotatedWith(Autowired.class)
            .orShould().beAnnotatedWith(Value.class)
            .orShould().beAnnotatedWith("jakarta.inject.Inject");

    @ArchTest
    static final ArchRule noClassIsPreAuthorized = noClasses()
            .should().beAnnotatedWith(PreAuthorize.class);

    @ArchTest
    static final ArchRule noMethodIsPreAuthorized = noMethods()
            .should().beAnnotatedWith(PreAuthorize.class);

    @ArchTest
    static final ArchRule noAdminControllers = noClasses()
            .that().areAnnotatedWith(RestController.class)
            .or().haveSimpleNameEndingWith("Controller")
            .should().haveSimpleNameStartingWith("Admin");

    @ArchTest
    static final ArchRule onlyRepositoriesTouchFirestore = noClasses()
            .that().resideOutsideOfPackage("..repository..")
            .should().dependOnClassesThat().resideInAPackage("com.google.cloud.firestore..");

    @ArchTest
    static final ArchRule onlyClientsTouchWebClient = noClasses()
            .that().resideOutsideOfPackage("..client..")
            .should().dependOnClassesThat().resideInAPackage("org.springframework.web.reactive.function.client..");

    @ArchTest
    static final ArchRule servicesDoNotUseHttpTypes = noClasses()
            .that().resideInAPackage("..service..")
            .should().dependOnClassesThat().resideInAnyPackage("org.springframework.http..",
                    "org.springframework.web..");
}

package com.shopmcp.notification;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noMethods;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.library.GeneralCodingRules;
import org.springframework.security.access.prepost.PreAuthorize;

@AnalyzeClasses(packages = "com.shopmcp.notification", importOptions = ImportOption.DoNotIncludeTests.class)
class ArchitectureTest {

    @ArchTest
    static final ArchRule controllersDoNotUseRepositoriesOrClients = noClasses()
            .that().resideInAPackage("..controller..")
            .should().dependOnClassesThat().resideInAnyPackage("..repository..", "..client..");

    @ArchTest
    static final ArchRule noFieldInjection = GeneralCodingRules.NO_CLASSES_SHOULD_USE_FIELD_INJECTION;

    @ArchTest
    static final ArchRule noClassUsesMethodSecurity = noClasses().should().beAnnotatedWith(PreAuthorize.class);

    @ArchTest
    static final ArchRule noMethodUsesMethodSecurity = noMethods().should().beAnnotatedWith(PreAuthorize.class);

    @ArchTest
    static final ArchRule noControllerIsAdminOnly = noClasses().that().resideInAPackage("..controller..")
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
    static final ArchRule servicesHaveNoHttpTypes = noClasses()
            .that().resideInAPackage("..service..")
            .should().dependOnClassesThat().resideInAnyPackage("org.springframework.http..",
                    "org.springframework.web..");

    @ArchTest
    static final ArchRule entitiesStayBehindServices = noClasses()
            .that().resideInAPackage("..controller..")
            .should().dependOnClassesThat().resideInAPackage("..entity..");
}

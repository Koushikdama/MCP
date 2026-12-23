package com.shopmcp.product;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noMethods;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.library.GeneralCodingRules;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.RestController;

@AnalyzeClasses(packages = "com.shopmcp.product", importOptions = ImportOption.DoNotIncludeTests.class)
class ArchitectureTest {

    @ArchTest
    static final ArchRule controllersStayOnHttp = noClasses().that().resideInAPackage("..controller..")
            .should().dependOnClassesThat().resideInAnyPackage("..repository..", "..client..",
                    "com.google.cloud.firestore..");

    @ArchTest
    static final ArchRule onlyRepositoriesTouchFirestore = noClasses().that()
            .resideOutsideOfPackage("..repository..")
            .should().dependOnClassesThat().resideInAPackage("com.google.cloud.firestore..");

    @ArchTest
    static final ArchRule onlyClientsUseWebClient = noClasses().that()
            .resideOutsideOfPackages("..client..", "..config..")
            .should().dependOnClassesThat().resideInAPackage("org.springframework.web.reactive.function.client..");

    @ArchTest
    static final ArchRule servicesDoNotDependOnControllers = noClasses().that().resideInAPackage("..service..")
            .should().dependOnClassesThat().resideInAPackage("..controller..");

    @ArchTest
    static final ArchRule noFieldInjection = GeneralCodingRules.NO_CLASSES_SHOULD_USE_FIELD_INJECTION;

    @ArchTest
    static final ArchRule noStandardStreams = GeneralCodingRules.NO_CLASSES_SHOULD_ACCESS_STANDARD_STREAMS;

    @ArchTest
    static final ArchRule noClassIsPermissionGuarded = noClasses().should().beAnnotatedWith(PreAuthorize.class);

    @ArchTest
    static final ArchRule noMethodIsPermissionGuarded = noMethods().should().beAnnotatedWith(PreAuthorize.class);

    @ArchTest
    static final ArchRule noRoleNamedControllers = noClasses().that().areAnnotatedWith(RestController.class)
            .or().haveSimpleNameEndingWith("Controller")
            .should().haveSimpleNameStartingWith("Admin")
            .orShould().haveSimpleNameStartingWith("Vendor");
}

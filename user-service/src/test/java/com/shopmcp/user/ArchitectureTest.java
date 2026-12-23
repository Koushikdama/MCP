package com.shopmcp.user;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noMethods;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.library.GeneralCodingRules;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.RestController;

@AnalyzeClasses(packages = "com.shopmcp.user", importOptions = ImportOption.DoNotIncludeTests.class)
class ArchitectureTest {

    @ArchTest
    static final ArchRule controllersStayOnHttp = noClasses()
            .that().resideInAPackage("com.shopmcp.user.controller..")
            .should().dependOnClassesThat()
            .resideInAnyPackage("com.shopmcp.user.repository..", "com.shopmcp.user.client..");

    @ArchTest
    static final ArchRule onlyRepositoriesTouchFirestore = noClasses()
            .that().resideOutsideOfPackage("com.shopmcp.user.repository..")
            .should().dependOnClassesThat().resideInAPackage("com.google.cloud.firestore..");

    @ArchTest
    static final ArchRule noFieldInjection = GeneralCodingRules.NO_CLASSES_SHOULD_USE_FIELD_INJECTION;

    @ArchTest
    static final ArchRule noClassIsPreAuthorized = noClasses().should().beAnnotatedWith(PreAuthorize.class);

    @ArchTest
    static final ArchRule noMethodIsPreAuthorized = noMethods().should().beAnnotatedWith(PreAuthorize.class);

    @ArchTest
    static final ArchRule noAdminControllers = noClasses()
            .that().areAnnotatedWith(RestController.class)
            .or().haveSimpleNameEndingWith("Controller")
            .should().haveSimpleNameStartingWith("Admin");
}

package com.shopmcp.payment.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noMethods;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.library.GeneralCodingRules;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.RestController;

@AnalyzeClasses(packages = "com.shopmcp.payment", importOptions = ImportOption.DoNotIncludeTests.class)
class ArchitectureTest {

    @ArchTest
    static final ArchRule CONTROLLERS_DO_NOT_USE_REPOSITORIES_OR_CLIENTS = noClasses()
            .that().resideInAPackage("..controller..")
            .should().dependOnClassesThat().resideInAnyPackage("..repository..", "..client..");

    @ArchTest
    static final ArchRule NO_FIELD_INJECTION = GeneralCodingRules.NO_CLASSES_SHOULD_USE_FIELD_INJECTION;

    @ArchTest
    static final ArchRule NO_CLASS_USES_PRE_AUTHORIZE = noClasses()
            .should().beAnnotatedWith(PreAuthorize.class);

    @ArchTest
    static final ArchRule NO_METHOD_USES_PRE_AUTHORIZE = noMethods()
            .should().beAnnotatedWith(PreAuthorize.class);

    @ArchTest
    static final ArchRule NO_ADMIN_CONTROLLERS = noClasses()
            .that().resideInAPackage("..controller..")
            .or().areAnnotatedWith(RestController.class)
            .should().haveSimpleNameStartingWith("Admin");

    @ArchTest
    static final ArchRule ONLY_REPOSITORIES_TOUCH_FIRESTORE = noClasses()
            .that().resideOutsideOfPackage("..repository..")
            .should().dependOnClassesThat().resideInAPackage("com.google.cloud.firestore..");

    @ArchTest
    static final ArchRule SERVICES_DO_NOT_USE_HTTP_TYPES = noClasses()
            .that().resideInAPackage("..service..")
            .should().dependOnClassesThat().resideInAnyPackage("org.springframework.http..",
                    "org.springframework.web..");
}

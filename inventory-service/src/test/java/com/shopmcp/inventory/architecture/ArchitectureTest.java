package com.shopmcp.inventory.architecture;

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
import org.springframework.stereotype.Service;
import org.springframework.web.bind.annotation.RestController;

@AnalyzeClasses(packages = "com.shopmcp.inventory", importOptions = ImportOption.DoNotIncludeTests.class)
class ArchitectureTest {

    private static final String INJECT = "jakarta.inject.Inject";

    @ArchTest
    static final ArchRule controllersDoNotTouchRepositoriesOrClients = noClasses()
            .that().resideInAPackage("..controller..")
            .should().dependOnClassesThat().resideInAnyPackage("..repository..", "..client..");

    @ArchTest
    static final ArchRule onlyRepositoriesTouchFirestore = noClasses()
            .that().resideOutsideOfPackages("..repository..")
            .should().dependOnClassesThat().resideInAPackage("com.google.cloud.firestore..");

    @ArchTest
    static final ArchRule onlyClientsTouchWebClient = noClasses()
            .that().resideOutsideOfPackages("..client..")
            .should().dependOnClassesThat()
            .haveFullyQualifiedName("org.springframework.web.reactive.function.client.WebClient");

    @ArchTest
    static final ArchRule noFieldInjection = noFields()
            .should().beAnnotatedWith(Autowired.class)
            .orShould().beAnnotatedWith(INJECT)
            .orShould().beAnnotatedWith(Value.class);

    @ArchTest
    static final ArchRule noClassUsesPreAuthorize = noClasses()
            .should().beAnnotatedWith(PreAuthorize.class);

    @ArchTest
    static final ArchRule noMethodUsesPreAuthorize = noMethods()
            .should().beAnnotatedWith(PreAuthorize.class);

    @ArchTest
    static final ArchRule noControllerIsNamedAfterARole = noClasses()
            .that().areAnnotatedWith(RestController.class)
            .or().haveSimpleNameEndingWith("Controller")
            .should().haveSimpleNameStartingWith("Admin")
            .orShould().haveSimpleNameStartingWith("Vendor");

    @ArchTest
    static final ArchRule noServiceIsNamedAfterARole = noClasses()
            .that().areAnnotatedWith(Service.class)
            .should().haveSimpleNameStartingWith("Admin")
            .orShould().haveSimpleNameStartingWith("Vendor");
}

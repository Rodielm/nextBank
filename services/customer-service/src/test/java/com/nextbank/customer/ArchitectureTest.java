package com.nextbank.customer;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;

@AnalyzeClasses(packages = "com.nextbank.customer", importOptions = ImportOption.DoNotIncludeTests.class)
class ArchitectureTest {

    @ArchTest
    static final ArchRule domainIsFrameworkFree = noClasses().that().resideInAPackage("..domain..")
            .should().dependOnClassesThat().resideInAnyPackage(
                    "org.springframework..", "jakarta..", "javax..", "..adapter..", "..application..")
            .because("the domain must not depend on frameworks or outer layers (hexagonal architecture)");

    @ArchTest
    static final ArchRule applicationDoesNotDependOnAdapters = noClasses().that().resideInAPackage("..application..")
            .should().dependOnClassesThat().resideInAPackage("..adapter..")
            .because("the application layer talks to the outside only through ports");

    @ArchTest
    static final ArchRule webAdapterDoesNotReachIntoPersistence = noClasses().that().resideInAPackage("..adapter.in..")
            .should().dependOnClassesThat().resideInAPackage("..adapter.out..")
            .because("inbound adapters talk to use cases only, never to persistence");

    @ArchTest
    static final ArchRule persistenceDoesNotDependOnWeb = noClasses().that().resideInAPackage("..adapter.out..")
            .should().dependOnClassesThat().resideInAPackage("..adapter.in..");

    @ArchTest
    static final ArchRule controllersDoNotTouchDomainStateDirectly = noClasses().that().resideInAPackage("..adapter.in.web..")
            .should().dependOnClassesThat().haveFullyQualifiedName("com.nextbank.customer.application.port.CustomerRepository")
            .because("controllers call use cases, not repositories");
}

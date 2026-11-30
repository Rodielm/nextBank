package com.nextbank.account;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.fields;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noMethods;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;

@AnalyzeClasses(packages = "com.nextbank.account", importOptions = ImportOption.DoNotIncludeTests.class)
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
            .should().dependOnClassesThat().haveFullyQualifiedName("com.nextbank.account.application.port.AccountRepository")
            .because("controllers call use cases, not repositories");

    @ArchTest
    static final ArchRule noFloatingPointFieldsInDomain = fields().that().areDeclaredInClassesThat()
            .resideInAPackage("..domain..")
            .should().notHaveRawType(double.class).andShould().notHaveRawType(float.class)
            .andShould().notHaveRawType(Double.class).andShould().notHaveRawType(Float.class)
            .because("invariant I1: money never uses float or double");

    @ArchTest
    static final ArchRule noFloatingPointReturnsInDomain = noMethods().that().areDeclaredInClassesThat()
            .resideInAPackage("..domain..")
            .should().haveRawReturnType(double.class).orShould().haveRawReturnType(float.class)
            .because("invariant I1: money never uses float or double");
}

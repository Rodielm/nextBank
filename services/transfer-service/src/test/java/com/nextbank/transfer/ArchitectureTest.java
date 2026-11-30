package com.nextbank.transfer;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.fields;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noMethods;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;

@AnalyzeClasses(packages = "com.nextbank.transfer", importOptions = ImportOption.DoNotIncludeTests.class)
class ArchitectureTest {

    @ArchTest
    static final ArchRule domainIsFrameworkFree = noClasses().that().resideInAPackage("..domain..")
            .should().dependOnClassesThat().resideInAnyPackage("org.springframework..", "jakarta..", "javax..",
                    "..adapter..", "..application..", "tools.jackson..", "io.github.resilience4j..")
            .because("the domain must not depend on frameworks or outer layers");

    @ArchTest
    static final ArchRule applicationIsFrameworkFree = noClasses().that().resideInAPackage("..application..")
            .should().dependOnClassesThat().resideInAnyPackage("org.springframework..", "jakarta..", "javax..",
                    "..adapter..", "io.github.resilience4j..", "tools.jackson..")
            .because("use cases are plain Java wired in config; slf4j is the only allowed outside dependency");

    @ArchTest
    static final ArchRule inboundAdaptersDoNotReachOutboundOnes = noClasses().that().resideInAPackage("..adapter.in..")
            .should().dependOnClassesThat().resideInAPackage("..adapter.out..");

    @ArchTest
    static final ArchRule outboundAdaptersDoNotDependOnInboundOnes = noClasses().that().resideInAPackage("..adapter.out..")
            .should().dependOnClassesThat().resideInAPackage("..adapter.in..");

    @ArchTest
    static final ArchRule noFloatingPointFieldsInDomain = fields().that().areDeclaredInClassesThat()
            .resideInAPackage("..domain..")
            .should().notHaveRawType(double.class).andShould().notHaveRawType(float.class)
            .andShould().notHaveRawType(Double.class).andShould().notHaveRawType(Float.class)
            .because("invariant I1: money never uses float or double");

    @ArchTest
    static final ArchRule noFloatingPointReturnsInDomain = noMethods().that().areDeclaredInClassesThat()
            .resideInAPackage("..domain..")
            .should().haveRawReturnType(double.class).orShould().haveRawReturnType(float.class);
}

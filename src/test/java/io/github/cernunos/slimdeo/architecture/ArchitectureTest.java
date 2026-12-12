// SPDX-License-Identifier: AGPL-3.0-only

package io.github.cernunos.slimdeo.architecture;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import org.junit.jupiter.api.Test;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.Architectures.layeredArchitecture;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;

class ArchitectureTest {
    private static final JavaClasses PRODUCTION_CLASSES = new ClassFileImporter()
            .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
            .importPackages("io.github.cernunos.slimdeo");

    @Test
    void dependenciesFollowTheApplicationBoundaries() {
        layeredArchitecture().consideringOnlyDependenciesInLayers()
                .layer("Bootstrap").definedBy("io.github.cernunos.slimdeo.bootstrap..")
                .layer("Exposition").definedBy("io.github.cernunos.slimdeo.exposition..")
                .layer("Application").definedBy("io.github.cernunos.slimdeo.application..")
                .layer("Infrastructure").definedBy("io.github.cernunos.slimdeo.infrastructure..")
                .layer("Domain").definedBy("io.github.cernunos.slimdeo.domain..")
                .ensureAllClassesAreContainedInArchitecture()
                .whereLayer("Bootstrap").mayNotBeAccessedByAnyLayer()
                .whereLayer("Exposition").mayOnlyBeAccessedByLayers("Bootstrap")
                .whereLayer("Application").mayOnlyBeAccessedByLayers("Bootstrap", "Exposition", "Infrastructure")
                .whereLayer("Infrastructure").mayOnlyBeAccessedByLayers("Bootstrap")
                .whereLayer("Domain").mayOnlyBeAccessedByLayers("Application", "Infrastructure")
                .check(PRODUCTION_CLASSES);
    }

    @Test
    void domainDecisionsDependOnValueTypes() {
        classes().that().resideInAPackage("io.github.cernunos.slimdeo.domain..")
                .should().onlyDependOnClassesThat().resideInAnyPackage("io.github.cernunos.slimdeo.domain..",
                        "java.lang..", "java.math..", "java.time..", "java.util..")
                .check(PRODUCTION_CLASSES);
    }

    @Test
    void desktopAndFrameworkDependenciesStayOutOfTheCore() {
        noClasses().that().resideInAnyPackage("io.github.cernunos.slimdeo.application..", "io.github.cernunos.slimdeo.domain..")
                .should().dependOnClassesThat().resideInAnyPackage("javafx..", "org.springframework..",
                        "jakarta.persistence..", "javax.xml..", "org.w3c.dom..", "org.xml.sax..")
                .check(PRODUCTION_CLASSES);
    }

    @Test
    void fileDesktopProcessAndNativeOperationsBelongToInfrastructure() {
        noClasses().that().resideOutsideOfPackage("io.github.cernunos.slimdeo.infrastructure..")
                .should().dependOnClassesThat()
                .haveNameMatching("java\\.nio\\.file\\.(Files|FileSystems|SecureDirectoryStream)"
                        + "|java\\.nio\\.channels\\.(FileChannel|FileLock)"
                        + "|java\\.awt\\.Desktop(\\$.*)?"
                        + "|java\\.lang\\.foreign\\..*"
                        + "|java\\.lang\\.(Process|ProcessBuilder|ProcessHandle|Runtime)(\\$.*)?")
                .check(PRODUCTION_CLASSES);
    }

    @Test
    void topLevelPackagesHaveNoDependencyCycles() {
        slices().matching("io.github.cernunos.slimdeo.(*)..").should().beFreeOfCycles().check(PRODUCTION_CLASSES);
    }
}

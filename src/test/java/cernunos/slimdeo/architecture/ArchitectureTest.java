// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.architecture;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import org.junit.jupiter.api.Test;

import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAnyPackage;
import static com.tngtech.archunit.core.domain.properties.HasName.Predicates.nameMatching;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.Architectures.layeredArchitecture;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ArchitectureTest {
    private static final JavaClasses PRODUCTION_CLASSES = new ClassFileImporter()
            .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
            .importPackages("cernunos.slimdeo");

    @Test
    void dependenciesFollowTheApplicationBoundaries() {
        layeredArchitecture().consideringOnlyDependenciesInLayers()
                .layer("Bootstrap").definedBy("cernunos.slimdeo.bootstrap..")
                .layer("Exposition").definedBy("cernunos.slimdeo.exposition..")
                .layer("Application").definedBy("cernunos.slimdeo.application..")
                .layer("Infrastructure").definedBy("cernunos.slimdeo.infrastructure..")
                .layer("Domain").definedBy("cernunos.slimdeo.domain..")
                .ensureAllClassesAreContainedInArchitecture()
                .whereLayer("Bootstrap").mayNotBeAccessedByAnyLayer()
                .whereLayer("Exposition").mayOnlyBeAccessedByLayers("Bootstrap")
                .whereLayer("Application").mayOnlyBeAccessedByLayers("Bootstrap", "Exposition", "Infrastructure")
                .whereLayer("Infrastructure").mayOnlyBeAccessedByLayers("Bootstrap")
                .whereLayer("Domain").mayOnlyBeAccessedByLayers("Application", "Bootstrap", "Exposition", "Infrastructure")
                .check(PRODUCTION_CLASSES);
    }

    @Test
    void domainDecisionsDependOnValueTypes() {
        classes().that().resideInAPackage("cernunos.slimdeo.domain..")
                .should().onlyDependOnClassesThat(resideInAnyPackage("cernunos.slimdeo.domain..",
                        "java.lang..", "java.math..", "java.time..", "java.util..")
                        .or(nameMatching("java\\.nio\\.file\\.Path|java\\.text\\.Normalizer(\\$.*)?")))
                .check(PRODUCTION_CLASSES);
    }

    @Test
    void desktopAndFrameworkDependenciesStayOutOfTheCore() {
        noClasses().that().resideInAnyPackage("cernunos.slimdeo.application..", "cernunos.slimdeo.domain..")
                .should().dependOnClassesThat().resideInAnyPackage("javafx..", "org.springframework..",
                        "jakarta.persistence..", "javax.xml..", "org.w3c.dom..", "org.xml.sax..")
                .check(PRODUCTION_CLASSES);
    }

    @Test
    void desktopAndLauncherShareDomainValuesAndUseApplicationForDecisions() {
        noClasses().that().resideInAnyPackage("cernunos.slimdeo.exposition..", "cernunos.slimdeo.bootstrap..")
                .should().dependOnClassesThat(resideInAnyPackage("cernunos.slimdeo.domain..")
                        .and(nameMatching(
                                "cernunos\\.slimdeo\\.domain\\.batch\\.(BatchPlan(\\$.*)?|BatchQueue\\$Move)"
                                        + "|cernunos\\.slimdeo\\.domain\\.conversion\\."
                                        + "(AudioMode|BatchRecipe|VideoTreatment(\\$.*)?)").negate()))
                .check(PRODUCTION_CLASSES);
    }

    @Test
    void coreClassesBelongToAnExplicitResponsibility() {
        var misplaced = PRODUCTION_CLASSES.stream()
                .filter(type -> type.getPackageName().equals("cernunos.slimdeo.application")
                        || type.getPackageName().equals("cernunos.slimdeo.domain"))
                .map(JavaClass::getName)
                .toList();
        assertTrue(misplaced.isEmpty(), () -> "Core classes without a responsibility package: " + misplaced);
    }

    @Test
    void fileDesktopProcessAndNativeOperationsBelongToInfrastructure() {
        noClasses().that().resideOutsideOfPackage("cernunos.slimdeo.infrastructure..")
                .should().dependOnClassesThat()
                .haveNameMatching("java\\.nio\\.file\\.(Files|FileSystems|SecureDirectoryStream)"
                        + "|java\\.nio\\.channels\\.(FileChannel|FileLock)"
                        + "|java\\.awt\\.Desktop(\\$.*)?"
                        + "|java\\.lang\\.foreign\\..*"
                        + "|java\\.lang\\.(Process|ProcessBuilder|ProcessHandle|Runtime)(\\$.*)?")
                .check(PRODUCTION_CLASSES);
    }

    @Test
    void applicationAndDomainPackagesHaveNoDependencyCycles() {
        slices().matching("cernunos.slimdeo.application.(*)..").should().beFreeOfCycles().check(PRODUCTION_CLASSES);
        slices().matching("cernunos.slimdeo.domain.(*)..").should().beFreeOfCycles().check(PRODUCTION_CLASSES);
    }

    @Test
    void topLevelPackagesHaveNoDependencyCycles() {
        slices().matching("cernunos.slimdeo.(*)..").should().beFreeOfCycles().check(PRODUCTION_CLASSES);
    }
}

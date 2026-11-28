/*
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package org.cibseven.bpm.flow.casework;

import static com.tngtech.archunit.base.DescribedPredicate.not;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.assignableTo;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;

/**
 * Structurally enforces the invariant {@link CaseTaskLinkService}'s class comment only documents
 * by convention: writing a {@link TaskExtension}'s case link must always happen alongside the
 * matching case-timeline entry, so nothing outside {@link CaseTaskLinkService} may call the
 * {@link TaskExtensionStore} write methods directly. Same unenforced-by-compiler gap class as
 * `docs/cib7-fork-engine-plan.md` §10 risk 8 (disposition-allowlist bypass).
 *
 * <p>Also enforces the equivalent invariant for {@link CaseAutomationDispatcher}: it is the one
 * choke point that associates an automation-started process instance with its case, so nothing
 * else may call {@link CaseProcessInstanceStore#associate}.
 */
@AnalyzeClasses(
    packages = "org.cibseven.bpm.flow.casework",
    importOptions = { ImportOption.DoNotIncludeTests.class }
)
public class CaseworkAtomicityArchTest {

  @ArchTest
  static final ArchRule onlyCaseTaskLinkServiceMaySaveTaskExtensions = noClasses()
      .that(not(assignableTo(CaseTaskLinkService.class)))
      .should().callMethod(TaskExtensionStore.class, "save", TaskExtension.class)
      .because("CaseTaskLinkService is the one choke point that keeps a task's case-link write "
          + "and its case-timeline event write atomic; saving a TaskExtension anywhere else could "
          + "produce a link with no matching timeline entry.");

  @ArchTest
  static final ArchRule onlyCaseTaskLinkServiceMaySeedTaskExtensions = noClasses()
      .that(not(assignableTo(CaseTaskLinkService.class)))
      .should().callMethod(TaskExtensionStore.class, "getOrCreate", String.class)
      .because("getOrCreate is the read-or-seed half of the same write path as save(...) and must "
          + "stay behind the same choke point.");

  @ArchTest
  static final ArchRule onlyCaseAutomationDispatcherMayAssociateProcessInstances = noClasses()
      .that(not(assignableTo(CaseAutomationDispatcher.class)))
      .should().callMethod(CaseProcessInstanceStore.class, "associate", String.class, String.class)
      .because("CaseAutomationDispatcher is the one choke point that associates an "
          + "automation-started process instance with its case; associating one anywhere else "
          + "could produce an association with no matching dispatch/CASE_EVENT.");

}

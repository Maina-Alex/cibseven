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
package org.cibseven.bpm.spring.boot.starter.flowcasework;

import static org.assertj.core.api.Assertions.assertThat;

import org.cibseven.bpm.flow.casework.CaseService;
import org.cibseven.bpm.spring.boot.starter.flowcasework.test.TestFlowCaseworkApplication;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.context.ApplicationContext;
import org.springframework.test.context.junit.jupiter.SpringExtension;

/**
 * With this module's own property left at its default ({@code false}), none of flow-casework's
 * Spring beans should exist at all - proving this starter is additive, not a regression on the
 * base starter's own default wiring (the engine's own {@code DataSource}/schema setup is
 * completely untouched either way).
 */
@ExtendWith(SpringExtension.class)
@SpringBootTest(
    classes = { TestFlowCaseworkApplication.class },
    webEnvironment = WebEnvironment.NONE,
    properties = {
        "camunda.bpm.process-engine-name=caseworkDisabledEngine",
        "camunda.bpm.database.schema-update=true"
        // cibseven.bpm.flow.casework.enabled left at its default (false) deliberately.
    })
class FlowCaseworkDisabledByDefaultIT {

  @Autowired
  private ApplicationContext applicationContext;

  @Test
  void noCaseworkBeansExistWhenNotEnabled() {
    assertThat(applicationContext.getBeanNamesForType(CaseService.class)).isEmpty();
  }

}

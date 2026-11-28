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

import java.util.Properties;

import javax.sql.DataSource;

import jakarta.persistence.EntityManagerFactory;

import org.cibseven.bpm.engine.HistoryService;
import org.cibseven.bpm.engine.IdentityService;
import org.cibseven.bpm.engine.RuntimeService;
import org.cibseven.bpm.engine.TaskService;
import org.cibseven.bpm.flow.audit.AuditTimelineQueryService;
import org.cibseven.bpm.flow.casework.CaseAutomationDispatcher;
import org.cibseven.bpm.flow.casework.CaseAutomationRuleStore;
import org.cibseven.bpm.flow.casework.CaseEventStore;
import org.cibseven.bpm.flow.casework.CaseProcessInstanceStore;
import org.cibseven.bpm.flow.casework.CaseService;
import org.cibseven.bpm.flow.casework.CaseStore;
import org.cibseven.bpm.flow.casework.CaseTaskLinkService;
import org.cibseven.bpm.flow.casework.CaseTimelineQueryService;
import org.cibseven.bpm.flow.casework.JpaCaseAutomationRuleStore;
import org.cibseven.bpm.flow.casework.JpaCaseEventStore;
import org.cibseven.bpm.flow.casework.JpaCaseProcessInstanceStore;
import org.cibseven.bpm.flow.casework.JpaCaseStore;
import org.cibseven.bpm.flow.casework.JpaTaskExtensionStore;
import org.cibseven.bpm.flow.casework.TaskExtensionStore;
import org.cibseven.bpm.spring.boot.starter.CamundaBpmAutoConfiguration;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.AutoConfigureAfter;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean;
import org.springframework.orm.jpa.vendor.HibernateJpaVendorAdapter;

/**
 * Opt-in auto-configuration wiring {@code flow-casework}'s Case/TaskExtension/case-automation
 * services into a running application (see docs/cib7-fork-engine-plan.md §8a) when
 * {@code cibseven.bpm.flow.casework.enabled=true}. Additive and off by default: when disabled,
 * none of these beans exist and nothing about the base starter's own wiring changes.
 *
 * <p>Deliberately shares the engine's own {@link DataSource} rather than opening a second
 * connection pool for a second JPA setup - the engine persists via MyBatis, not JPA, so there is
 * no competing {@code EntityManagerFactory} to conflict with from the engine's side.
 * {@link CaseworkSchemaMigrationRunner} is taken as an (otherwise unused) constructor parameter
 * on the {@code EntityManagerFactory} bean purely to force Spring to build it first, since
 * Hibernate's {@code hbm2ddl.auto=validate} (set below) checks the schema at factory-creation time.
 *
 * <p>If {@code spring-boot-starter-data-jpa} is on the classpath (it is, as a direct dependency
 * of this module), Spring Boot's own {@code JpaBaseConfiguration} still auto-configures its own,
 * separate, {@code @Primary}-marked {@code EntityManagerFactory} with no {@code @EntityScan}
 * (defaulting to scanning from the application's own main class downward, which never includes
 * {@code org.cibseven.bpm.flow.casework}) - defining this module's own factory does NOT make
 * Spring Boot back off, because the two beans have different names. Left unqualified, any
 * {@code @Autowired EntityManagerFactory} resolves to Spring Boot's {@code @Primary} one instead
 * of this one, which has zero entities registered and fails with
 * {@code UnknownEntityTypeException} the moment a store tries to use it - confirmed the hard way
 * by actually running this module's own integration test, not assumed. Every consumer below is
 * therefore explicitly {@code @Qualifier}-ed to this bean by name rather than relying on type-only
 * autowiring or on {@code @Primary} resolution.
 *
 * <p>Declared {@code @AutoConfigureAfter(CamundaBpmAutoConfiguration.class)} for configuration-
 * registration ordering consistency with the rest of this plan's starters, though not strictly
 * required: the actual bean instantiation order below is already forced by Spring's own
 * constructor-dependency graph (this class's beans depend on {@code RuntimeService}/
 * {@code TaskService}/etc. beans the base starter registers), independent of configuration
 * class processing order.
 */
@Configuration
@EnableConfigurationProperties(FlowCaseworkProperties.class)
@ConditionalOnProperty(prefix = FlowCaseworkProperties.PREFIX, name = "enabled", havingValue = "true")
@AutoConfigureAfter(CamundaBpmAutoConfiguration.class)
public class FlowCaseworkAutoConfiguration {

  @Bean
  public CaseworkSchemaMigrationRunner caseworkSchemaMigrationRunner(DataSource dataSource) {
    return new CaseworkSchemaMigrationRunner(dataSource);
  }

  @Bean
  public LocalContainerEntityManagerFactoryBean caseworkEntityManagerFactory(
      DataSource dataSource, CaseworkSchemaMigrationRunner schemaMigrationRunner) {
    LocalContainerEntityManagerFactoryBean emfBean = new LocalContainerEntityManagerFactoryBean();
    emfBean.setDataSource(dataSource);
    emfBean.setPersistenceUnitName("flow-casework");
    // CaseEntity and its sibling @Entity classes are package-private (flow-casework keeps its
    // JPA entities an implementation detail), so the package is named here as a plain string
    // rather than via Class.getPackageName() on one of them.
    emfBean.setPackagesToScan("org.cibseven.bpm.flow.casework");
    emfBean.setJpaVendorAdapter(new HibernateJpaVendorAdapter());
    Properties jpaProperties = new Properties();
    jpaProperties.setProperty("hibernate.hbm2ddl.auto", "validate");
    emfBean.setJpaProperties(jpaProperties);
    return emfBean;
  }

  @Bean
  public CaseStore caseStore(
      @Qualifier("caseworkEntityManagerFactory") EntityManagerFactory entityManagerFactory) {
    return new JpaCaseStore(entityManagerFactory);
  }

  @Bean
  public TaskExtensionStore taskExtensionStore(
      @Qualifier("caseworkEntityManagerFactory") EntityManagerFactory entityManagerFactory) {
    return new JpaTaskExtensionStore(entityManagerFactory);
  }

  @Bean
  public CaseEventStore caseEventStore(
      @Qualifier("caseworkEntityManagerFactory") EntityManagerFactory entityManagerFactory) {
    return new JpaCaseEventStore(entityManagerFactory);
  }

  @Bean
  public CaseAutomationRuleStore caseAutomationRuleStore(
      @Qualifier("caseworkEntityManagerFactory") EntityManagerFactory entityManagerFactory) {
    return new JpaCaseAutomationRuleStore(entityManagerFactory);
  }

  @Bean
  public CaseProcessInstanceStore caseProcessInstanceStore(
      @Qualifier("caseworkEntityManagerFactory") EntityManagerFactory entityManagerFactory) {
    return new JpaCaseProcessInstanceStore(entityManagerFactory);
  }

  @Bean
  public AuditTimelineQueryService auditTimelineQueryService(
      HistoryService historyService, TaskService taskService) {
    return new AuditTimelineQueryService(historyService, taskService);
  }

  @Bean
  public CaseAutomationDispatcher caseAutomationDispatcher(RuntimeService runtimeService,
      CaseAutomationRuleStore caseAutomationRuleStore, CaseProcessInstanceStore caseProcessInstanceStore,
      CaseEventStore caseEventStore) {
    return new CaseAutomationDispatcher(runtimeService, caseAutomationRuleStore, caseProcessInstanceStore,
        caseEventStore);
  }

  @Bean
  public CaseTaskLinkService caseTaskLinkService(TaskService taskService, IdentityService identityService,
      TaskExtensionStore taskExtensionStore, CaseEventStore caseEventStore,
      CaseAutomationDispatcher caseAutomationDispatcher) {
    return new CaseTaskLinkService(taskService, identityService, taskExtensionStore, caseEventStore,
        caseAutomationDispatcher);
  }

  @Bean
  public CaseTimelineQueryService caseTimelineQueryService(AuditTimelineQueryService auditTimelineQueryService,
      CaseEventStore caseEventStore, TaskExtensionStore taskExtensionStore,
      CaseProcessInstanceStore caseProcessInstanceStore) {
    return new CaseTimelineQueryService(auditTimelineQueryService, caseEventStore, taskExtensionStore,
        caseProcessInstanceStore);
  }

  // Named flowCaseService, not caseService: CIB7's own SpringProcessEngineServicesConfiguration
  // already registers a bean named "caseService" (of the unrelated native CMMN CaseService type,
  // org.cibseven.bpm.engine.CaseService) - a same-named @Bean method here collides on bean name
  // even though the types differ, which only surfaced by actually running a Spring context.
  @Bean
  public CaseService flowCaseService(CaseStore caseStore, CaseEventStore caseEventStore,
      IdentityService identityService) {
    return new CaseService(caseStore, caseEventStore, identityService);
  }

}

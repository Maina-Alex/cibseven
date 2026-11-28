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
package org.cibseven.bpm.spring.boot.starter.flowrepository;

import java.util.Properties;

import javax.sql.DataSource;

import jakarta.persistence.EntityManagerFactory;

import org.cibseven.bpm.engine.RepositoryService;
import org.cibseven.bpm.flow.repository.JpaWorkflowVersionStore;
import org.cibseven.bpm.flow.repository.WorkflowDeploymentService;
import org.cibseven.bpm.flow.repository.WorkflowVersionStore;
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
 * Opt-in auto-configuration wiring {@code flow-repository}'s versioned-row deployment service into
 * a running application (see docs/cib7-fork-engine-plan.md §8a) when
 * {@code cibseven.bpm.flow.repository.enabled=true}. Additive and off by default: when disabled,
 * none of these beans exist and nothing about the base starter's own wiring changes.
 *
 * <p>Mirrors {@code starter-flow-casework}'s {@code FlowCaseworkAutoConfiguration} exactly,
 * including the same two lessons that round learned the hard way:
 *
 * <p>Deliberately shares the engine's own {@link DataSource} rather than opening a second
 * connection pool for a second JPA setup - the engine persists via MyBatis, not JPA, so there is
 * no competing {@code EntityManagerFactory} to conflict with from the engine's side.
 * {@link WorkflowRepositorySchemaMigrationRunner} is taken as an (otherwise unused) constructor
 * parameter on the {@code EntityManagerFactory} bean purely to force Spring to build it first,
 * since Hibernate's {@code hbm2ddl.auto=validate} (set below) checks the schema at
 * factory-creation time.
 *
 * <p>If {@code spring-boot-starter-data-jpa} is on the classpath (it is, as a direct dependency
 * of this module), Spring Boot's own {@code JpaBaseConfiguration} still auto-configures its own,
 * separate, {@code @Primary}-marked {@code EntityManagerFactory} with no {@code @EntityScan}
 * (defaulting to scanning from the application's own main class downward, which never includes
 * {@code org.cibseven.bpm.flow.repository}) - defining this module's own factory does NOT make
 * Spring Boot back off, because the two beans have different names. Left unqualified, any
 * {@code @Autowired EntityManagerFactory} resolves to Spring Boot's {@code @Primary} one instead
 * of this one, which has zero entities registered and fails with
 * {@code UnknownEntityTypeException} the moment a store tries to use it. Every consumer below is
 * therefore explicitly {@code @Qualifier}-ed to this bean by name rather than relying on type-only
 * autowiring or on {@code @Primary} resolution - learned the hard way in the casework round, so
 * this module is wired correctly from the start rather than re-discovering it.
 *
 * <p>Bean-name collision check done up front (the second lesson from the casework round, where a
 * method named {@code caseService} collided with CIB7's own native {@code caseService} bean):
 * {@code org.cibseven.bpm.engine.spring.SpringProcessEngineServicesConfiguration} registers beans
 * named {@code runtimeService}, {@code repositoryService}, {@code formService}, {@code taskService},
 * {@code historyService}, {@code identityService}, {@code managementService},
 * {@code authorizationService}, {@code caseService}, {@code filterService},
 * {@code externalTaskService}, {@code decisionService}. None of this module's own bean method
 * names ({@code workflowRepositorySchemaMigrationRunner}, {@code workflowRepositoryEntityManagerFactory},
 * {@code workflowVersionStore}, {@code workflowDeploymentService}) collide with any of those, so
 * no renaming was needed here - but the check was made explicitly, not assumed.
 *
 * <p>Declared {@code @AutoConfigureAfter(CamundaBpmAutoConfiguration.class)} for configuration-
 * registration ordering consistency with the rest of this plan's starters, though not strictly
 * required: the actual bean instantiation order below is already forced by Spring's own
 * constructor-dependency graph (this class's beans depend on the {@code RepositoryService} bean
 * the base starter registers), independent of configuration class processing order.
 */
@Configuration
@EnableConfigurationProperties(FlowRepositoryProperties.class)
@ConditionalOnProperty(prefix = FlowRepositoryProperties.PREFIX, name = "enabled", havingValue = "true")
@AutoConfigureAfter(CamundaBpmAutoConfiguration.class)
public class FlowRepositoryAutoConfiguration {

  @Bean
  public WorkflowRepositorySchemaMigrationRunner workflowRepositorySchemaMigrationRunner(DataSource dataSource) {
    return new WorkflowRepositorySchemaMigrationRunner(dataSource);
  }

  @Bean
  public LocalContainerEntityManagerFactoryBean workflowRepositoryEntityManagerFactory(
      DataSource dataSource, WorkflowRepositorySchemaMigrationRunner schemaMigrationRunner) {
    LocalContainerEntityManagerFactoryBean emfBean = new LocalContainerEntityManagerFactoryBean();
    emfBean.setDataSource(dataSource);
    emfBean.setPersistenceUnitName("flow-repository");
    // WorkflowVersionEntity is package-private (flow-repository keeps its JPA entity an
    // implementation detail), so the package is named here as a plain string rather than via
    // Class.getPackageName() on it.
    emfBean.setPackagesToScan("org.cibseven.bpm.flow.repository");
    emfBean.setJpaVendorAdapter(new HibernateJpaVendorAdapter());
    Properties jpaProperties = new Properties();
    jpaProperties.setProperty("hibernate.hbm2ddl.auto", "validate");
    emfBean.setJpaProperties(jpaProperties);
    return emfBean;
  }

  @Bean
  public WorkflowVersionStore workflowVersionStore(
      @Qualifier("workflowRepositoryEntityManagerFactory") EntityManagerFactory entityManagerFactory) {
    return new JpaWorkflowVersionStore(entityManagerFactory);
  }

  @Bean
  public WorkflowDeploymentService workflowDeploymentService(
      RepositoryService repositoryService, WorkflowVersionStore workflowVersionStore) {
    return new WorkflowDeploymentService(repositoryService, workflowVersionStore);
  }

}

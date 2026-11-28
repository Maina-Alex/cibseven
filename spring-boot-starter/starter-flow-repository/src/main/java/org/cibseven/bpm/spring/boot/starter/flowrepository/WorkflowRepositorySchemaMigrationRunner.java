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

import java.sql.Connection;
import java.sql.SQLException;

import javax.sql.DataSource;

import org.cibseven.bpm.flow.repository.WorkflowRepositorySchemaMigrator;

/**
 * Runs {@link WorkflowRepositorySchemaMigrator} against the application's own {@link DataSource}
 * eagerly, at bean-construction time - i.e. during Spring context startup, not lazily on first
 * use. Any bean that must only be created after the schema exists (the JPA
 * {@code EntityManagerFactory} bean, in particular, since Hibernate validates the schema at
 * factory-creation time) declares a constructor/factory-method parameter of this type purely to
 * force Spring's dependency graph to build this one first; the parameter itself is otherwise
 * unused. Mirrors {@code starter-flow-casework}'s {@code CaseworkSchemaMigrationRunner} exactly.
 */
public class WorkflowRepositorySchemaMigrationRunner {

  public WorkflowRepositorySchemaMigrationRunner(DataSource dataSource) {
    try (Connection connection = dataSource.getConnection()) {
      WorkflowRepositorySchemaMigrator.migrate(connection);
    } catch (SQLException e) {
      throw new IllegalStateException("Failed to run flow-repository's Liquibase changelog", e);
    }
  }

}

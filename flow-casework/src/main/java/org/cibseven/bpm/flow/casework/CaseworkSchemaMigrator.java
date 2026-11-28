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

import java.sql.Connection;

import liquibase.Contexts;
import liquibase.Liquibase;
import liquibase.database.Database;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;

/**
 * Applies {@code flow-casework-changelog.xml} to a connection before any {@code EntityManagerFactory}
 * for this module's persistence unit is built. {@code persistence.xml} runs Hibernate with
 * {@code hibernate.hbm2ddl.auto=validate}, which only checks that this changelog's result matches
 * what the JPA entities expect — it never creates or alters schema itself.
 */
public final class CaseworkSchemaMigrator {

  private static final String CHANGELOG_PATH =
      "org/cibseven/bpm/flow/casework/db/changelog/flow-casework-changelog.xml";

  private CaseworkSchemaMigrator() {
  }

  public static void migrate(Connection connection) {
    try {
      Database database = DatabaseFactory.getInstance()
          .findCorrectDatabaseImplementation(new JdbcConnection(connection));
      try (Liquibase liquibase = new Liquibase(CHANGELOG_PATH, new ClassLoaderResourceAccessor(), database)) {
        liquibase.update(new Contexts());
      }
    } catch (Exception e) {
      throw new IllegalStateException("Failed to apply flow-casework's Liquibase changelog", e);
    }
  }

}

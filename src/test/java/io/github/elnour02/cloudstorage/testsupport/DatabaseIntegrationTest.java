package io.github.elnour02.cloudstorage.testsupport;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;

import io.github.elnour02.cloudstorage.database.Database;

// Base class for every test that uses the real database (see PostgresTestDatabase). The tests are skipped when
// Docker is not running, and each one starts from an empty database
public abstract class DatabaseIntegrationTest {

    protected static Database database;

    @BeforeAll
    static void startDatabase() {
        database = PostgresTestDatabase.start();
    }

    // JUnit runs this before the subclasses' own @BeforeEach methods, so they can add their data to a clean database
    @BeforeEach
    void resetDatabase() throws Exception {
        PostgresTestDatabase.reset();
    }

}

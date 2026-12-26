package io.github.elnour02.cloudstorage.database;

import java.sql.Connection;
import java.sql.SQLException;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import oshi.SystemInfo;
import oshi.hardware.CentralProcessor;

import io.github.elnour02.cloudstorage.config.Config;

public class Database implements AutoCloseable {

    private final HikariDataSource dataSource;

    public Database(Config config) {
        HikariConfig poolConfig = new HikariConfig();
        
        poolConfig.setJdbcUrl(config.getDatabaseUrl());
        poolConfig.setUsername(config.getDatabaseUser());
        poolConfig.setPassword(config.getDatabasePassword());

        CentralProcessor processor = new SystemInfo().getHardware().getProcessor();
        // Two connections per physical core, the usual PostgreSQL pool sizing guideline. This pool is
        // separate from MAX_CONNECTIONS, which limits client sockets
        int maxConnections = processor.getPhysicalProcessorCount() * 2;
        int minIdle = Math.max(2, (int) Math.ceil(maxConnections * 0.25));

        poolConfig.setMaximumPoolSize(maxConnections);
        poolConfig.setMinimumIdle(minIdle);

        dataSource = new HikariDataSource(poolConfig);

        System.out.println("Available physical processors: " + processor.getPhysicalProcessorCount());
        System.out.println("Maximum database connections: " + maxConnections);
        System.out.println("Minimum database idle connections: " + minIdle);
    }

    public Connection getConnection() throws SQLException {
        return dataSource.getConnection();
    }

    @Override
    public void close() {
        dataSource.close();
    }
    
}

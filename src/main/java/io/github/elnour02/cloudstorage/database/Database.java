package io.github.elnour02.cloudstorage.database;

import java.sql.Connection;
import java.sql.SQLException;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;

import io.github.elnour02.cloudstorage.config.Config;

public class Database implements AutoCloseable {

    private final HikariDataSource dataSource;

    public Database(Config config) {
        HikariConfig poolConfig = new HikariConfig();
        
        poolConfig.setJdbcUrl(config.getDatabaseUrl());
        poolConfig.setUsername(config.getDatabaseUser());
        poolConfig.setPassword(config.getDatabasePassword());

        poolConfig.setMaximumPoolSize(config.getDbMaxPoolSize());
        poolConfig.setMinimumIdle(config.getDbMinIdle());

        dataSource = new HikariDataSource(poolConfig);
    }

    public Connection getConnection() throws SQLException {
        return dataSource.getConnection();
    }

    @Override
    public void close() {
        dataSource.close();
    }
    
}

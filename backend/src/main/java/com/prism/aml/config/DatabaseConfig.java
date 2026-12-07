package com.prism.aml.config;

import org.neo4j.driver.Driver;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.data.neo4j.core.DatabaseSelectionProvider;
import org.springframework.data.neo4j.core.transaction.Neo4jTransactionManager;
import org.springframework.data.neo4j.repository.config.EnableNeo4jRepositories;
import org.springframework.jdbc.support.JdbcTransactionManager;

import javax.sql.DataSource;

@Configuration(proxyBeanMethods = false)
@EnableNeo4jRepositories(basePackages = "com.prism.aml.module.graph", transactionManagerRef = "neo4jTransactionManager")
public class DatabaseConfig {

    @Bean({"transactionManager", "mysqlTransactionManager"})
    @Primary
    JdbcTransactionManager mysqlTransactionManager(DataSource dataSource) {
        return new JdbcTransactionManager(dataSource);
    }

    @Bean
    Neo4jTransactionManager neo4jTransactionManager(Driver driver, DatabaseSelectionProvider databases) {
        return new Neo4jTransactionManager(driver, databases);
    }
}

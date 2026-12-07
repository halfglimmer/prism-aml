package com.prism.aml.module.graph;

import org.neo4j.driver.Driver;
import org.neo4j.driver.Record;
import org.neo4j.driver.SessionConfig;
import org.neo4j.driver.TransactionCallback;
import org.neo4j.driver.TransactionConfig;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Map;

@Repository
public class GraphStore {

    private final Driver driver;
    private final SessionConfig database;

    public GraphStore(Driver driver, @Value("${spring.data.neo4j.database:neo4j}") String database) {
        this.driver = driver;
        this.database = SessionConfig.forDatabase(database);
    }

    public <T> T read(TransactionCallback<T> query) {
        try (var session = driver.session(database)) {
            return session.executeRead(query);
        }
    }

    public <T> T read(TransactionCallback<T> query, TransactionConfig configuration) {
        try (var session = driver.session(database)) {
            return session.executeRead(query, configuration);
        }
    }

    public <T> T write(TransactionCallback<T> query) {
        try (var session = driver.session(database)) {
            return session.executeWrite(query);
        }
    }

    public List<Record> read(String cypher, Map<String, Object> parameters) {
        return read(tx -> tx.run(cypher, parameters).list());
    }

    public void write(String cypher, Map<String, Object> parameters) {
        write(tx -> tx.run(cypher, parameters).consume());
    }
}

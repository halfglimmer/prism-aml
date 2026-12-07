package com.prism.aml;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.data.neo4j.Neo4jRepositoriesAutoConfiguration;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

@SpringBootApplication(exclude = Neo4jRepositoriesAutoConfiguration.class)
@ConfigurationPropertiesScan
public class PrismAmlApplication {

    public static void main(String[] args) {
        SpringApplication.run(PrismAmlApplication.class, args);
    }
}

package com.finlog;

import com.finlog.config.FinLogProperties;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
@EnableConfigurationProperties({FinLogProperties.class, com.finlog.mcp.McpProperties.class,
    com.finlog.newsletter.KitProperties.class})
public class FinLogApplication {

    public static void main(String[] args) {
        SpringApplication.run(FinLogApplication.class, args);
    }

}

package com.sleepsense.common.health;

import org.bson.Document;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.stereotype.Service;

@Service
public class HealthService {

    private static final Logger log = LoggerFactory.getLogger(HealthService.class);

    private final MongoTemplate mongoTemplate;

    public HealthService(MongoTemplate mongoTemplate) {
        this.mongoTemplate = mongoTemplate;
    }

    public HealthResponse check() {
        try {
            mongoTemplate.getDb().runCommand(new Document("ping", 1));
            return new HealthResponse("ok", "connected");
        } catch (RuntimeException error) {
            log.warn("MongoDB health check failed: {}", error.getMessage());
            return new HealthResponse("degraded", "disconnected");
        }
    }
}

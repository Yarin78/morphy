# Morphy Server

Spring Boot REST API server wrapping the morphy-cbh library for ChessBase database access.

## Build and Run

```bash
# Build the service
mvn clean install -pl morphy-server -am

# Run the service
mvn spring-boot:run -pl morphy-server

# Or run the JAR directly
java -jar morphy-server/target/morphy-server-0.1-SNAPSHOT.jar

# As on the user's own machine, serving the web app too (see CLAUDE.md, the local profile)
mvn package -pl morphy-server -am -Pwith-ui -DskipTests
java -jar morphy-server/target/morphy-server-0.1-SNAPSHOT.jar --spring.profiles.active=local
```

## API Endpoints

### Health Check
```
GET http://localhost:8080/api/health
```

Returns service health status.

## Configuration

Application properties are in `src/main/resources/application.properties`.

Default configuration:
- Port: 8080
- Application name: morphy-server
- Log level: INFO (DEBUG for se.yarin.morphy packages)

## Testing

```bash
mvn test -pl morphy-server
```

# ==========================================
# Stage 1: Build
# ==========================================
FROM eclipse-temurin:21-jdk AS build

WORKDIR /app

# Copy Maven wrapper and configuration
COPY .mvn/ .mvn/
COPY mvnw pom.xml ./

# Download dependencies
RUN chmod +x mvnw && ./mvnw dependency:go-offline

# Copy application source
COPY src/ src/

# Build executable JAR
RUN ./mvnw clean package -DskipTests


# ==========================================
# Stage 2: Runtime
# ==========================================
FROM eclipse-temurin:21-jre

WORKDIR /app

# Create non-root application user
RUN groupadd --system appgroup && \
    useradd --system --gid appgroup appuser

# Copy executable JAR from build stage and Set ownership
COPY --from=build --chown=appuser:appgroup /app/target/notification-system-v2-0.0.1-SNAPSHOT.jar app.jar

# Run application as non-root user
USER appuser

HEALTHCHECK --interval=30s --timeout=5s --retries=3 --start-period=40s \
    CMD curl --fail --silent http://localhost:8080/actuator/health/liveness  || exit 1

EXPOSE 8080

ENTRYPOINT ["java", "-jar", "app.jar"]
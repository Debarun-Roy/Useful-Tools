# ── Stage 1: Build the WAR with Maven ────────────────────────────────────────
FROM maven:3.9-eclipse-temurin-17 AS build
WORKDIR /app

# Cache dependencies
COPY Useful-Tools/pom.xml .
RUN mvn dependency:go-offline -B

# Copy source and build WAR
COPY Useful-Tools/src ./src
COPY contracts/backend-support /contracts/backend-support
# Same authoritative seed path expected by pom.xml; never a second edited copy.
COPY docs/03_EmoteUtils/catalog /docs/03_EmoteUtils/catalog
RUN mvn clean package -DskipTests -B


# ── Stage 2: Deploy the WAR to Tomcat ────────────────────────────────────────
FROM tomcat:11.0-jdk17

# Remove default apps
RUN rm -rf /usr/local/tomcat/webapps/*

# Copy built WAR
COPY --from=build /app/target/UsefulTools.war /usr/local/tomcat/webapps/ROOT.war

RUN mkdir -p /databases
ENV SQLITE_DB_PATH=/databases/UsefulTools.db
EXPOSE 8080
COPY Useful-Tools/docker-entrypoint.sh /usr/local/bin/usefultools-entrypoint.sh
RUN chmod 0755 /usr/local/bin/usefultools-entrypoint.sh
ENTRYPOINT ["/usr/local/bin/usefultools-entrypoint.sh"]

# The Java version that compiles the jar, in .github/custom-actions/clojure-env.
FROM eclipse-temurin:25-jre

# ADD gives its --chmod to a folder that it creates, too.
RUN mkdir -p /opt/opentelemetry

# For the health check in docker-compose.yml.
RUN apt-get update && apt-get install -y --no-install-recommends curl && rm -rf /var/lib/apt/lists/*

# Attached only when JAVA_TOOL_OPTIONS names it, as the Helm chart does when
# opentelemetry.enabled is set.
ADD --checksum=sha256:da44154cea128257779c8a782b9651fd7c0c6aa177cd3810f9a867ac8509555d --chmod=644 \
    https://github.com/open-telemetry/opentelemetry-java-instrumentation/releases/download/v2.34.0/opentelemetry-javaagent.jar \
    /opt/opentelemetry/opentelemetry-javaagent.jar

# The folders that Athens writes to belong to the user that it runs as.
RUN mkdir -p /srv/athens/datascript /srv/athens/secure-store /srv/athens/assets /srv/athens/logs \
    && chown -R 1000:1000 /srv/athens

# Copy from local working directory
COPY target/athens-lan-party-standalone.jar /srv/athens/
COPY script/docker-run-lan-party.sh /srv/athens/
COPY script/athens-cli /usr/local/bin/

# Set athens as the working directory
WORKDIR /srv/athens/

# Expose ports
EXPOSE 3010

# A number, because Kubernetes cannot tell whether a named user is root.
USER 1000:1000

# serve jar file
CMD ["/srv/athens/docker-run-lan-party.sh"]

# Logging: By default docker uses the json-file driver to store container
# logs and can be found in : /var/lib/docker/containers/[container-id]/[container-id]-json.log:w

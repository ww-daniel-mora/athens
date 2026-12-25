# A base, just JVM. openjdk:16 (previously here) is no longer published on
# Docker Hub; eclipse-temurin is the maintained successor to the old official
# openjdk images. Pinned to 17 specifically (not whatever's locally latest) to
# match scripts/verify-fluree.sh's own explicit JAVA17_HOME override for
# running anything against Fluree 2.0.3 - that script's comment cites
# fluree/db#163 (leftover non-daemon Netty workers after a connection
# closes) as the reason. This AOT jar's classes were compiled under the same
# Java 17 for consistency, and a runtime older than the compiling JVM can't
# load its classes regardless.
FROM eclipse-temurin:17-jre

# Attached only when JAVA_TOOL_OPTIONS names it, as the Helm chart does when
# opentelemetry.enabled is set.
ADD --checksum=sha256:da44154cea128257779c8a782b9651fd7c0c6aa177cd3810f9a867ac8509555d --chmod=644 \
    https://github.com/open-telemetry/opentelemetry-java-instrumentation/releases/download/v2.34.0/opentelemetry-javaagent.jar \
    /opt/opentelemetry/opentelemetry-javaagent.jar

RUN mkdir -p /srv/athens/db

# Copy from local working directory
COPY target/athens-lan-party-standalone.jar /srv/athens/
COPY script/docker-run-lan-party.sh /srv/athens/

# Set athens as the working directory
WORKDIR /srv/athens/

# Expose ports
EXPOSE 3010

# serve jar file
CMD ["/srv/athens/docker-run-lan-party.sh"]

# Logging: By default docker uses the json-file driver to store container
# logs and can be found in : /var/lib/docker/containers/[container-id]/[container-id]-json.log:w

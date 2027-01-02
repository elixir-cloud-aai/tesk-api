# Builds the application from source, so that a plain `docker build .` is all
# that is needed. Java 21, as in `pom.xml`; the base images are pinned by digest
# and updated by Dependabot
FROM eclipse-temurin:21-jdk@sha256:a23dfdaf46f0fed2a5332565fe504fc02cfe0149ca68f6a58722ab96020cf68d AS build
# The Maven wrapper downloads the .zip of Maven and checks its SHA-256 sum
# (`.mvn/wrapper/maven-wrapper.properties`); without `unzip` it would fetch the
# .tar.gz instead, which the sum does not match
RUN apt-get update && \
    apt-get install -y --no-install-recommends unzip && \
    rm -rf /var/lib/apt/lists/*
WORKDIR /src
COPY .mvn .mvn
COPY mvnw pom.xml ./
COPY src src
RUN ./mvnw -B -Dmaven.test.skip=true package \
    && cp target/tesk-*.jar /app.jar

FROM eclipse-temurin:21-jre@sha256:29a28010cbba870b62ada5c495c258393aef8476c9ba886059de4901024bbd6b
# Install the Ubuntu updates available at build time, which the pinned base image
# gets only once upstream rebuilds it and the digest above is bumped; rebuilds of
# the same commit may thus get newer OS packages. The build fails if an index
# can't be fetched, or if updates are still kept back (listing them), instead of
# leaving them out silently. Same as in the images of FOCA and TES AuthZ
RUN apt-get update --error-on=any && \
    DEBIAN_FRONTEND=noninteractive \
        apt-get upgrade -y --with-new-pkgs --no-install-recommends \
            -o Dpkg::Options::=--force-confdef \
            -o Dpkg::Options::=--force-confold && \
    simulation="$(apt-get -s dist-upgrade)" && \
    if printf '%s\n' "${simulation}" | grep '^Inst '; then \
        echo "Updates kept back (listed above), see Dockerfile" >&2; \
        exit 1; \
    fi && \
    rm -rf /var/lib/apt/lists/*
# Pebble, the service manager of the Ubuntu base image, belongs to no package
# (so that the updates above don't reach it) and isn't used: the entry point
# starts Java directly
RUN rm -rf /usr/bin/pebble /var/lib/pebble
# Run as non-root user; group 0 owns the home directory, so that arbitrary
# user IDs (e.g., on OpenShift, always in group 0) can use it too. The app
# writes only to `/tmp`; the Kubernetes client reads `~/.kube/config` (or
# `KUBECONFIG`) when it runs outside a cluster. The user `ubuntu` of the
# Ubuntu base image is removed, as it has UID 1000
ENV HOME=/home/tesk
RUN if id ubuntu > /dev/null 2>&1; then userdel --remove ubuntu; fi && \
    useradd --uid 1000 --gid 0 --create-home --home-dir "${HOME}" tesk && \
    chmod -R g=u "${HOME}"
VOLUME /tmp
COPY --from=build /app.jar /app.jar
WORKDIR ${HOME}
USER 1000:0
EXPOSE 8080
ENV JAVA_OPTS=""
ENTRYPOINT exec java $JAVA_OPTS -Djava.security.egd=file:/dev/./urandom -jar /app.jar

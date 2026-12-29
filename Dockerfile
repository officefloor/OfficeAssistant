# OfficeAssistant's image: the OfficeFloor application, its front end, Whisper
# for spoken prompts, and the Chromium browser shown on the person's screen
# through xpra.
#
# Built from what Maven has already built, so build first: mvn package
# Then: ./build-image.sh, which does both.

# Whisper, which turns what the person says into text inside the container, so
# their voice never leaves their computer. whisper.cpp and its model are MIT.
# Built for any processor of the image's kind, not only the one building it.
FROM debian:bookworm-slim AS whisper

ARG WHISPER_COMMIT=96ec4d9823e9d0211944172da35f9f29134af990
ARG WHISPER_MODEL_SHA256=60ed5bc3dd14eea856493d334349b405782ddcaf0028d4b5df4088345fba2efe

RUN apt-get update \
 && apt-get install --yes --no-install-recommends build-essential ca-certificates cmake curl \
 && rm -rf /var/lib/apt/lists/*

# whisper.cpp 1.9.6, by its commit so it can never change
RUN mkdir -p /tmp/whisper /out \
 && curl --fail --silent --show-error --location --retry 8 \
      "https://github.com/ggml-org/whisper.cpp/archive/${WHISPER_COMMIT}.tar.gz" \
      | tar --extract --gzip --strip-components=1 --directory /tmp/whisper \
 && cmake -S /tmp/whisper -B /tmp/whisper/build \
      -DCMAKE_BUILD_TYPE=Release \
      -DBUILD_SHARED_LIBS=OFF \
      -DGGML_NATIVE=OFF \
      -DGGML_OPENMP=OFF \
      -DWHISPER_BUILD_TESTS=OFF \
      -DWHISPER_BUILD_SERVER=OFF \
 && cmake --build /tmp/whisper/build --target whisper-cli --parallel \
 && cp /tmp/whisper/build/bin/whisper-cli /tmp/whisper/LICENSE /out/ \
 && rm -rf /tmp/whisper

# The base model, which understands many languages, checked so it is the one expected
RUN curl --fail --silent --show-error --location --retry 8 \
      "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/ggml-base.bin" \
      --output /out/ggml-base.bin \
 && echo "${WHISPER_MODEL_SHA256}  /out/ggml-base.bin" | sha256sum --check

FROM debian:bookworm-slim

LABEL org.opencontainers.image.title="OfficeAssistant" \
      org.opencontainers.image.description="A small business's own IT team for its online presence" \
      org.opencontainers.image.source="https://github.com/officefloor/OfficeAssistant" \
      org.opencontainers.image.licenses="Apache-2.0"

# xpra.org's own packages, pinned so the server matches the xpra clients
# OfficeBootstrap installs on Mac and Windows. Debian's own xpra is too old.
RUN apt-get update \
 && apt-get install --yes --no-install-recommends ca-certificates curl \
 && curl --fail --silent --show-error --location --retry 8 https://xpra.org/xpra.asc \
      --output /usr/share/keyrings/xpra.asc \
 && echo "deb [signed-by=/usr/share/keyrings/xpra.asc] https://xpra.org/dists bookworm main" \
      > /etc/apt/sources.list.d/xpra.list

# The browser and its display, Java for the server, the JDK that OfficeBuild's
# tools build the person's applications with, and Git, which keeps
# each change to them on a branch of its own. Chromium is the open
# source browser Chrome is built on, so it runs and updates from Debian.
RUN apt-get update \
 && apt-get install --yes --no-install-recommends \
      ca-certificates \
      chromium \
      curl \
      fonts-liberation \
      fonts-noto-color-emoji \
      git \
      openjdk-17-jdk-headless \
      wmctrl \
      x11-utils \
      xpra=7.0-r0-1 \
      xpra-x11=7.0-r0-1 \
      xvfb \
 && rm -rf /var/lib/apt/lists/*

# Maven, which builds the person's applications, from Apache, checked, as
# Debian's is too old for current plugins. The same as a developer uses, so an
# application builds the same way in OfficeAssistant and in their IDE. Apache 2.0.
ARG MAVEN_VERSION=3.9.16
ARG MAVEN_SHA512=831a8591fe20c8243b1dbe7d71e3244f31d1665b0804b2e825e38cbbe5ce0cafb8338851f90780735568773e0a6cd07bbec107cda0b896b008b861075358b6f6
RUN curl --fail --silent --show-error --location --retry 8 \
      "https://repo.maven.apache.org/maven2/org/apache/maven/apache-maven/${MAVEN_VERSION}/apache-maven-${MAVEN_VERSION}-bin.tar.gz" \
      --output /tmp/maven.tar.gz \
 && echo "${MAVEN_SHA512}  /tmp/maven.tar.gz" | sha512sum --check \
 && mkdir -p /opt/maven \
 && tar --extract --gzip --file /tmp/maven.tar.gz --strip-components=1 --directory /opt/maven \
 && rm /tmp/maven.tar.gz \
 && ln -s /opt/maven/bin/mvn /usr/local/bin/mvn \
 && mvn --version

# Node and pnpm, which build the front ends of the person's applications. Node
# from nodejs.org, checked, as Debian's is too old for Vite. MIT licensed.
# pnpm's install script links its native binary, from its own package for this
# processor, so it is never downloaded when run.
ARG NODE_VERSION=22.22.1
ARG NODE_SHA256_AMD64=9a6bc82f9b491279147219f6a18add1e18424dce90d41d2a5fcd69d4924ba3aa
ARG NODE_SHA256_ARM64=0f3550d58d45e5d3cf7103d9e3f69937f09fe82fb5dd474c66a5d816fa58c9ee
ARG PNPM_VERSION=12.26.0
ARG TARGETARCH
RUN case "${TARGETARCH:-amd64}" in \
      amd64) arch=x64; sha256="${NODE_SHA256_AMD64}" ;; \
      arm64) arch=arm64; sha256="${NODE_SHA256_ARM64}" ;; \
      *) echo "No Node for ${TARGETARCH}" >&2; exit 1 ;; \
    esac \
 && apt-get update \
 && apt-get install --yes --no-install-recommends xz-utils \
 && rm -rf /var/lib/apt/lists/* \
 && curl --fail --silent --show-error --location --retry 8 \
      "https://nodejs.org/dist/v${NODE_VERSION}/node-v${NODE_VERSION}-linux-${arch}.tar.xz" \
      --output /tmp/node.tar.xz \
 && echo "${sha256}  /tmp/node.tar.xz" | sha256sum --check \
 && tar --extract --xz --file /tmp/node.tar.xz --strip-components=1 --directory /usr/local \
      --exclude CHANGELOG.md --exclude README.md --exclude LICENSE --exclude 'share/doc' \
 && rm /tmp/node.tar.xz \
 && npm install --global "pnpm@${PNPM_VERSION}" \
 && npm cache clean --force

# AWS Emulator, on which the person's application runs while they try it. The
# latest release when the image is built, as its fixes and coverage come only
# in the latest. OfficeBuild starts it on loopback, with telemetry off, and
# keeps it running between runs of the application. See The application's
# window in docs/lifecycle.md. AWS_EMULATOR_RELEASE names the latest release,
# so a new release is fetched rather than an older one kept in Docker's cache,
# and what is tested is what ships. It is installed only here, as the image is
# built: once built, the image runs the emulator it was tested with.
ARG AWS_EMULATOR_RELEASE=latest
RUN echo "AWS Emulator ${AWS_EMULATOR_RELEASE}" \
 && case "${TARGETARCH:-amd64}" in \
      amd64|arm64) arch="${TARGETARCH:-amd64}" ;; \
      *) echo "No AWS Emulator for ${TARGETARCH}" >&2; exit 1 ;; \
    esac \
 && curl --fail --silent --show-error --location --retry 8 \
      "https://downloads.aws.com/aws-emulator/packages/aws-emulator/LTS/latest/aws-emulator_${arch}.deb" \
      --output /tmp/aws-emulator.deb \
 && apt-get update \
 && apt-get install --yes --no-install-recommends /tmp/aws-emulator.deb \
 && rm -rf /var/lib/apt/lists/* /tmp/aws-emulator.deb \
 && /opt/aws-emulator/bin/aws-emulator -v
ENV PATH=/opt/aws-emulator/bin:$PATH \
    EMULATOR_TELEMETRY=off \
    OFFICECLOUD_EMULATOR_MODE=installed

# PostgreSQL 16, standing in for the person's Aurora DSQL database while they
# try the application, as AWS Emulator's DSQL can not yet run what JPA sends.
# DSQL matches PostgreSQL 16, which Debian bookworm does not have, so from
# PostgreSQL's own packages, pinned. OfficeCloud starts it as the person, with
# its data in their home, so no database is made here. PostgreSQL licence.
ARG POSTGRESQL_VERSION=16.16-1.pgdg12+1
RUN curl --fail --silent --show-error --location --retry 8 https://www.postgresql.org/media/keys/ACCC4CF8.asc \
      --output /usr/share/keyrings/postgresql.asc \
 && echo "deb [signed-by=/usr/share/keyrings/postgresql.asc] https://apt.postgresql.org/pub/repos/apt bookworm-pgdg main" \
      > /etc/apt/sources.list.d/postgresql.list \
 && mkdir -p /etc/postgresql-common/createcluster.d \
 && echo "create_main_cluster = false" > /etc/postgresql-common/createcluster.d/no-main-cluster.conf \
 && apt-get update \
 && apt-get install --yes --no-install-recommends "postgresql-16=${POSTGRESQL_VERSION}" \
      "postgresql-client-16=${POSTGRESQL_VERSION}" \
 && rm -rf /var/lib/apt/lists/* \
 && /usr/lib/postgresql/16/bin/postgres --version
ENV OFFICECLOUD_DATABASE_MODE=installed

# The browser the black box tests of the person's applications run in:
# Playwright's own build of Chromium, headless, with the libraries it needs.
# Its version is the one OfficeBuild names, which the template's tests are
# checked to name, given by build-image.sh and the image's workflow from
# OfficeBuild. Fixed here, so a test never downloads it.
ARG PLAYWRIGHT_VERSION
ENV PLAYWRIGHT_BROWSERS_PATH=/opt/ms-playwright
RUN test -n "${PLAYWRIGHT_VERSION}" \
 && pnpm dlx "playwright@${PLAYWRIGHT_VERSION}" install --with-deps --only-shell chromium \
 && rm -rf /var/lib/apt/lists/* /root/.cache /root/.local/share/pnpm \
 && chmod -R a+rX /opt/ms-playwright

# The front end's MCP server, officecloud-vite-mcp, from the Vite plugin at the
# version OfficeBuild was built with, so nothing is fetched while building. It
# has no dependencies of its own, so is unpacked as it is. build-image.sh puts
# it in target/npm, checked against its registry.
COPY target/npm/officecloud-vite.tgz /tmp/officecloud-vite.tgz
RUN mkdir -p /opt/officecloud-vite \
 && tar --extract --gzip --file /tmp/officecloud-vite.tgz --strip-components=1 --directory /opt/officecloud-vite \
 && rm /tmp/officecloud-vite.tgz \
 && chmod 755 /opt/officecloud-vite/bin/officecloud-vite-mcp.js \
 && ln -s /opt/officecloud-vite/bin/officecloud-vite-mcp.js /usr/local/bin/officecloud-vite-mcp

# The front end's checker, from OfficeBuild, which formats the code of the
# person's front end then checks it, with OfficeBuild's rules. mvn package puts
# it in target/quality-web. Its packages are installed here from its lock file,
# their scripts not run, so OfficeBuild's quality goal fetches nothing.
COPY target/quality-web/ /opt/officebuild-quality-web/
RUN cd /opt/officebuild-quality-web \
 && pnpm install --frozen-lockfile --prod --ignore-scripts \
 && rm -rf /root/.cache /root/.local/share/pnpm \
 && chmod -R a+rX /opt/officebuild-quality-web
ENV OFFICEBUILD_QUALITY_WEB=/opt/officebuild-quality-web

# Playwright's MCP server, attached to the window where the person tries the
# application, so the AI sees and works it through OfficeBuild's MCP server.
# At a fixed version, its scripts not run, as it uses the window's own browser.
ARG PLAYWRIGHT_MCP_VERSION=0.0.86
RUN mkdir -p /opt/playwright-mcp \
 && cd /opt/playwright-mcp \
 && pnpm add --ignore-scripts "@playwright/mcp@${PLAYWRIGHT_MCP_VERSION}" \
 && rm -rf /root/.cache /root/.local/share/pnpm \
 && chmod -R a+rX /opt/playwright-mcp \
 && printf '#!/bin/sh\nexec node /opt/playwright-mcp/node_modules/@playwright/mcp/cli.js "$@"\n' > /usr/local/bin/playwright-mcp \
 && chmod 755 /usr/local/bin/playwright-mcp

# A person of its own, never root, with its home for settings, sign ins and the
# browser profile, and a folder for the code of the person's applications.
# Created here so a new volume mounted on either starts owned by this person.
# Its Maven repository is in its home, so components are downloaded once. When
# developing locally, the computer's own Maven repository is mounted there
# instead. See README.md.
RUN useradd --uid 1000 --user-group --create-home --home-dir /home/assistant --shell /bin/bash assistant \
 && mkdir -p /home/assistant/.m2/repository /home/assistant/.config /home/assistant/.run /work \
 && chmod 700 /home/assistant/.run \
 && chown -R assistant:assistant /home/assistant /work

ENV HOME=/home/assistant \
    OFFICEASSISTANT_WORK=/work \
    XDG_RUNTIME_DIR=/home/assistant/.run \
    LANG=C.UTF-8

# pnpm refuses a package published in the last day. OfficeFloor's own are let
# through, as only OfficeFloor publishes them, so a new release is used at once,
# by applications made before the template said the same
ENV pnpm_config_minimum_release_age_exclude='["@officefloor/*"]'

# Whisper and its model change least of all, so come first
COPY --from=whisper /out/whisper-cli /usr/local/bin/whisper-cli
COPY --from=whisper /out/ggml-base.bin /out/LICENSE /usr/local/share/officeassistant/whisper/

# Libraries change least, so are a layer of their own, and an update usually
# downloads only the application's own small jar
COPY target/lib/ /opt/officeassistant/lib/
COPY target/officeassistant.jar /opt/officeassistant/officeassistant.jar

# The server, telling it the xpra display connected, the AI's browser,
# and OfficeBuild's MCP server over standard input and output for development.
# OfficeBuild provides the MCP for building, never OfficeAssistant.
COPY docker/officeassistant-start /usr/local/bin/officeassistant-start
COPY docker/officeassistant-browser /usr/local/bin/officeassistant-browser
COPY docker/officeassistant-display-connected /usr/local/bin/officeassistant-display-connected
COPY docker/officebuild-mcp /usr/local/bin/officebuild-mcp
RUN chmod 755 /usr/local/bin/officeassistant-start /usr/local/bin/officeassistant-browser /usr/local/bin/officeassistant-display-connected /usr/local/bin/officebuild-mcp

USER assistant
WORKDIR /home/assistant

# 7878 is the web interface. 14500 is xpra, which shows the application's window.
# OfficeBootstrap publishes both on the computer's own 127.0.0.1 only. 7879 is
# OfficeBuild's MCP server, and 7880 OfficeAssistant's own, with the web
# window's tools, each reached by the AI container over the Docker network and
# never published. See README.md.
EXPOSE 7878 7879 7880 14500

# The server starts first. When the person's xpra client connects, the
# application's window shows, so they see windows appear: the application, or a
# notice that it will be shown there once built. OfficeAssistant opens in the
# person's own browser.
ENTRYPOINT ["/usr/local/bin/officeassistant-start"]

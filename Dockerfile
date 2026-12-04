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
 && curl --fail --silent --show-error --location \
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
RUN curl --fail --silent --show-error --location \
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
 && curl --fail --silent --show-error --location https://xpra.org/xpra.asc \
      --output /usr/share/keyrings/xpra.asc \
 && echo "deb [signed-by=/usr/share/keyrings/xpra.asc] https://xpra.org/dists bookworm main" \
      > /etc/apt/sources.list.d/xpra.list

# The browser and its display, Java for the server, and the JDK and Maven that
# OfficeBuild's tools build the person's applications with. Chromium is the open
# source browser Chrome is built on, so it runs and updates from Debian.
RUN apt-get update \
 && apt-get install --yes --no-install-recommends \
      ca-certificates \
      chromium \
      curl \
      fonts-liberation \
      fonts-noto-color-emoji \
      maven \
      openjdk-17-jdk-headless \
      xpra=7.0-r0-1 \
      xpra-x11=7.0-r0-1 \
      xvfb \
 && rm -rf /var/lib/apt/lists/*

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

# Whisper and its model change least of all, so come first
COPY --from=whisper /out/whisper-cli /usr/local/bin/whisper-cli
COPY --from=whisper /out/ggml-base.bin /out/LICENSE /usr/local/share/officeassistant/whisper/

# Libraries change least, so are a layer of their own, and an update usually
# downloads only the application's own small jar
COPY target/lib/ /opt/officeassistant/lib/
COPY target/officeassistant.jar /opt/officeassistant/officeassistant.jar

# The server, the short testing window on the xpra display, the AI's browser,
# and OfficeBuild's MCP server over standard input and output for development.
# OfficeBuild provides the MCP, not OfficeAssistant.
COPY docker/officeassistant-start /usr/local/bin/officeassistant-start
COPY docker/officeassistant-browser /usr/local/bin/officeassistant-browser
COPY docker/officeassistant-testing-window /usr/local/bin/officeassistant-testing-window
COPY docker/testing-window.html /usr/local/share/officeassistant/testing-window.html
COPY docker/officebuild-mcp /usr/local/bin/officebuild-mcp
RUN chmod 755 /usr/local/bin/officeassistant-start /usr/local/bin/officeassistant-browser /usr/local/bin/officeassistant-testing-window /usr/local/bin/officebuild-mcp

USER assistant
WORKDIR /home/assistant

# 7878 is the web interface. 14500 is xpra, which shows the testing window.
# OfficeBootstrap publishes both on the computer's own 127.0.0.1 only. 7879 is
# OfficeBuild's MCP server, reached by the AI container over the Docker network
# and never published. See README.md.
EXPOSE 7878 7879 14500

# The server starts first. Then a short testing window confirms xpra works when
# the person's xpra client connects. OfficeAssistant opens in the person's own
# browser.
ENTRYPOINT ["/usr/local/bin/officeassistant-start"]

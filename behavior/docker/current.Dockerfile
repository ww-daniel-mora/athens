FROM clojure:temurin-21-tools-deps AS build

RUN apt-get update \
    && apt-get install -y --no-install-recommends curl ca-certificates xz-utils \
    && curl -fsSLO https://nodejs.org/dist/v22.15.0/node-v22.15.0-linux-x64.tar.xz \
    && tar -xJf node-v22.15.0-linux-x64.tar.xz -C /usr/local --strip-components=1 \
    && corepack enable \
    && rm node-v22.15.0-linux-x64.tar.xz \
    && rm -rf /var/lib/apt/lists/*

WORKDIR /athens
COPY . .
RUN yarn install --frozen-lockfile --network-timeout 10000000
RUN clojure -P
RUN yarn components && npx shadow-cljs compile app

ENV ATHENS_DEBUG=true
# Pinned bootstrap-token - matches the one behavior/run-differential.mjs and
# scripts/playwright-boot-check.mjs send, so POST /api/v1/auth/bootstrap
# succeeds without either script needing to scrape a randomly-generated one
# out of container logs.
ENV CONFIG_EDN="{:http {:port 3000} :nrepl {:port 8300} :in-memory? true :bootstrap-token \"e2e-test-bootstrap-token-not-for-real-use\"}"
EXPOSE 3000
CMD ["clojure", "-M:athens"]

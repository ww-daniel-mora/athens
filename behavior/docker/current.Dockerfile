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
ENV CONFIG_EDN="{:http {:port 3000} :nrepl {:port 8300} :in-memory? true}"
EXPOSE 3000
CMD ["clojure", "-M:athens"]

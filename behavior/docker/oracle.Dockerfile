FROM clojure:temurin-17-tools-deps AS build

RUN apt-get update \
    && apt-get install -y --no-install-recommends curl ca-certificates xz-utils \
    && curl -fsSLO https://nodejs.org/dist/v16.20.2/node-v16.20.2-linux-x64.tar.xz \
    && tar -xJf node-v16.20.2-linux-x64.tar.xz -C /usr/local --strip-components=1 \
    && corepack enable \
    && rm node-v16.20.2-linux-x64.tar.xz \
    && rm -rf /var/lib/apt/lists/*

WORKDIR /athens
COPY . .
RUN yarn install --frozen-lockfile --network-timeout 10000000
RUN clojure -P
RUN yarn components && npx shadow-cljs compile app

EXPOSE 3000
CMD ["yarn", "client:e2e:server"]

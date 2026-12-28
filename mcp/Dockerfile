# The packages are plain JavaScript, the same for each platform. So they are installed on
# the machine that builds: yarn can crash in the emulator of another one.
FROM --platform=$BUILDPLATFORM node:24-alpine AS packages
WORKDIR /srv/athens-mcp
COPY package.json yarn.lock ./
RUN yarn install --production --frozen-lockfile

FROM node:24-alpine
WORKDIR /srv/athens-mcp
COPY package.json ./
COPY --from=packages /srv/athens-mcp/node_modules ./node_modules
COPY src ./src

ARG VERSION=dev
ENV VERSION=$VERSION PORT=3020
EXPOSE 3020

# A number, because Kubernetes cannot tell whether a named user is root.
USER 1000:1000
CMD ["node", "src/main.ts"]

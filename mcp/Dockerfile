FROM node:24-alpine
WORKDIR /srv/athens-mcp
COPY package.json yarn.lock ./
RUN yarn install --production --frozen-lockfile && yarn cache clean
COPY src ./src

ARG VERSION=dev
ENV VERSION=$VERSION PORT=3020
EXPOSE 3020

# A number, because Kubernetes cannot tell whether a named user is root.
USER 1000:1000
CMD ["node", "src/main.ts"]

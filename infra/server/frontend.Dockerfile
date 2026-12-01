# Both websites. "website" answers with the finished pages of the shop, "door" is the only part that faces the internet.
FROM node:24-slim AS build
WORKDIR /src
COPY frontend/package.json frontend/package-lock.json ./
RUN npm ci --no-audit --no-fund
COPY frontend .
RUN npm run build

FROM node:24-slim AS website
WORKDIR /app
COPY --from=build /src/dist/shop .
USER node
ENV HOST=0.0.0.0 PORT=4300
EXPOSE 4300
CMD ["node", "server/server.mjs"]

FROM caddy:2-alpine AS door
COPY infra/server/Caddyfile /etc/caddy/Caddyfile
COPY --from=build /src/dist/admin/browser /srv/admin

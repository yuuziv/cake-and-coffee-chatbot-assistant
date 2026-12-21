# syntax=docker/dockerfile:1
FROM node:24.19-alpine AS build
WORKDIR /src
COPY frontend/package.json frontend/package-lock.json ./
RUN --mount=type=cache,target=/root/.npm npm ci
COPY frontend/ ./
RUN npm run typecheck && npm run build

FROM nginxinc/nginx-unprivileged:stable-alpine AS runtime
COPY --chown=101:101 --chmod=0644 docker/frontend/default.conf /etc/nginx/conf.d/default.conf
COPY --from=build --chown=101:101 /src/dist /usr/share/nginx/html
USER 101:101
EXPOSE 8080

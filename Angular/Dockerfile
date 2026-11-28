# syntax=docker/dockerfile:1.7
# Builds the shell and every remote, then serves them from one origin with the API gateway behind /api.
FROM node:22.22-alpine AS build
WORKDIR /workspace
COPY package.json package-lock.json ./
RUN --mount=type=cache,target=/root/.npm npm ci --no-audit --no-fund
COPY . .
RUN npm run build

FROM nginx:1.29-alpine
COPY deploy/nginx.conf /etc/nginx/conf.d/default.conf
COPY --from=build /workspace/dist/shell/browser/ /usr/share/nginx/html/
# Remotes are served under /remotes/<name>/. CI will publish to versioned paths (Phase 2, Section 6.5).
COPY --from=build /workspace/dist/pos/browser/ /usr/share/nginx/html/remotes/pos/
COPY deploy/config.json deploy/federation.manifest.json /usr/share/nginx/html/

# ---------- build stage ----------
# Pinned to a digest-stable minor rather than :latest so a rebuild six months from now produces
# the same bundle. `node:20-alpine` alone still floats across patch releases, which is the
# usual reason a build that worked in CI fails on a colleague's machine.
FROM node:20.20-alpine AS build

WORKDIR /app

# Copy manifests first so the dependency layer is cached and only re-runs when they change.
# Copying the whole source first is the single most common Dockerfile mistake: every source
# edit then invalidates the install layer and each build re-downloads the dependency tree.
COPY package.json package-lock.json ./

# `npm ci` rather than `npm install`: it installs exactly what the lockfile pins and fails if
# the lockfile and manifest disagree, so a container build can never silently resolve a
# different dependency graph than the one that was tested.
RUN npm ci

COPY . .

# Vite inlines env vars at build time, so anything the app needs must be present now, not at
# container start. This is why VITE_API_BASE_URL is left unset by default and the app uses the
# relative /api/v1 path: a relative path is decided by the browser at runtime, which keeps one
# image deployable to every environment. Baking an absolute URL in here would tie the image to
# a single hostname.
RUN npm run build

# ---------- runtime stage ----------
FROM nginx:1.29-alpine AS runtime

# Drop the default config; ours handles SPA history fallback and the API proxy.
RUN rm /etc/nginx/conf.d/default.conf
COPY nginx.conf /etc/nginx/conf.d/app.conf
# Deliberately NOT in conf.d: nginx auto-loads every conf.d/*.conf into the http block, which
# would apply these headers twice from two different scopes. Placing it one level up means the
# explicit include directives in app.conf are the only thing that activates it.
COPY security-headers.conf /etc/nginx/security-headers.conf

# Static assets only - no node_modules, no build toolchain, no source maps in the served
# output beyond what Vite emits. The runtime image is a web server and a directory of files,
# which keeps the attack surface small.
COPY --from=build /app/dist /usr/share/nginx/html

EXPOSE 80

# A healthcheck so the orchestrator can tell "container running" from "app serving".
HEALTHCHECK --interval=30s --timeout=3s --start-period=5s --retries=3 \
  CMD wget --quiet --tries=1 --spider http://localhost/ || exit 1

CMD ["nginx", "-g", "daemon off;"]

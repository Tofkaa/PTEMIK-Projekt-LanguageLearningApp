# Stage 1: Build the React app (Vite)
FROM node:22.23.4-alpine@sha256:fe4f6d74e20370acb04ad889077d14d0f64a9c8ea6a42bc60cddf1e844699914 AS build
WORKDIR /app

# Függőségek telepítése (cache optimalizálva)
COPY package.json package-lock.json ./
RUN npm ci

# Forráskód másolása és buildelés
COPY . .
ARG VITE_OAUTH_AUTHORIZATION_BASE_URL
ENV VITE_OAUTH_AUTHORIZATION_BASE_URL=$VITE_OAUTH_AUTHORIZATION_BASE_URL
ARG VITE_APP_SECURITY_EXERCISE_SALT
ENV VITE_APP_SECURITY_EXERCISE_SALT=$VITE_APP_SECURITY_EXERCISE_SALT
RUN npm run build
RUN npm sbom --omit=dev --sbom-format=cyclonedx > frontend-sbom.json

# Stage 2: Serve with Nginx
FROM nginx:1.31.9-alpine@sha256:fb4658584bd9a916ffb6f6e365f97c25cfdb2923801f551ea08356e695f14ff7
RUN apk upgrade --no-cache && apk add --no-cache 'libexpat>=2.10.0-r0' 'zlib>=1.4-r0'

RUN rm /etc/nginx/conf.d/default.conf
COPY nginx.conf /etc/nginx/conf.d/default.conf
COPY redact-nginx-errors.awk /usr/local/lib/redact-nginx-errors.awk
COPY start-safe-error-log.sh /docker-entrypoint.d/99-safe-error-log.sh
RUN chmod 755 /docker-entrypoint.d/99-safe-error-log.sh
HEALTHCHECK --interval=30s --timeout=3s --start-period=10s --retries=3 CMD test -p /var/log/nginx/diagnostic.pipe && kill -0 "$(cat /run/nginx-log-redactor.pid)" && nginx -t

# Local SSL files are mounted read-only by Docker Compose at runtime.

COPY --from=build /app/dist /usr/share/nginx/html
COPY --from=build /app/frontend-sbom.json /usr/share/sbom/frontend.cdx.json

# Kilógatjuk a 80-as (HTTP) és 443-as (HTTPS) portokat is
EXPOSE 80 443

CMD ["nginx", "-g", "daemon off;"]

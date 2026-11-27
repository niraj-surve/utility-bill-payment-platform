# Builds one web app (APP=portal or console) and serves it with nginx, which also
# forwards /api to the back end so the browser sees a single origin (no CORS).
# Build from web/:  docker build --build-arg APP=portal -t billpay-portal .
FROM node:24-alpine AS build
WORKDIR /web
COPY package.json package-lock.json ./
RUN --mount=type=cache,target=/root/.npm npm ci --no-audit --no-fund
COPY . .
ARG APP=portal
RUN npx ng build ui && npx ng build api-client && npx ng build ${APP}

FROM nginx:1.29-alpine
ARG APP=portal
COPY docker/nginx.conf /etc/nginx/conf.d/default.conf
COPY docker/security-headers.conf /etc/nginx/snippets/security-headers.conf
COPY --from=build /web/dist/${APP}/browser /usr/share/nginx/html
EXPOSE 80

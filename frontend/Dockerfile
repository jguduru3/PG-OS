# ---- build ----
FROM node:22-alpine AS build
WORKDIR /src
COPY package.json package-lock.json ./
RUN npm ci
COPY . .
RUN npm run build

# ---- serve ----
FROM nginx:1.31-alpine
COPY docker/nginx.conf.tpl /etc/nginx/pgc.conf.tpl
COPY docker/security-headers.conf /etc/nginx/pgc-headers.conf
COPY docker/entrypoint.sh /entrypoint.sh
COPY --from=build /src/dist /usr/share/nginx/html
RUN chmod +x /entrypoint.sh && rm -f /etc/nginx/conf.d/default.conf
ENV PORT=8080
EXPOSE 8080
ENTRYPOINT ["/entrypoint.sh"]

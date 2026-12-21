FROM nginx:alpine

RUN apk add --no-cache openssl

COPY entrypoint/40-tls-bootstrap.sh /docker-entrypoint.d/40-tls-bootstrap.sh


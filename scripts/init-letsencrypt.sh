#!/bin/sh
set -eu

cd "$(dirname "$0")/.."

set -a
. ./.env
set +a

: "${DOMAIN:?Set DOMAIN in .env}"
: "${ACME_EMAIL:?Set ACME_EMAIL in .env}"

mkdir -p certbot/conf certbot/www

docker compose up -d nginx

temporary_cert="certbot/conf/live/$DOMAIN/fullchain.pem"
if [ -f "$temporary_cert" ]; then
  certificate_subject=$(openssl x509 -in "$temporary_cert" -noout -subject)
  certificate_issuer=$(openssl x509 -in "$temporary_cert" -noout -issuer)
  if [ "$certificate_subject" = "$certificate_issuer" ]; then
    rm -rf "certbot/conf/live/$DOMAIN"
    rm -rf "certbot/conf/archive/$DOMAIN"
    rm -f "certbot/conf/renewal/$DOMAIN.conf"
  fi
fi

docker run --rm \
  -v "$(pwd)/certbot/conf:/etc/letsencrypt" \
  -v "$(pwd)/certbot/www:/var/www/certbot" \
  certbot/certbot certonly \
  --webroot \
  --webroot-path=/var/www/certbot \
  --email "$ACME_EMAIL" \
  --agree-tos \
  --no-eff-email \
  -d "$DOMAIN"

if [ -d "certbot/conf/live/$DOMAIN-0001" ] && [ ! -L "certbot/conf/live/$DOMAIN" ]; then
  rm -rf "certbot/conf/live/$DOMAIN"
  ln -s "$DOMAIN-0001" "certbot/conf/live/$DOMAIN"
fi

docker compose exec nginx nginx -s reload

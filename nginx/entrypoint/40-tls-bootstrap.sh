#!/bin/sh
set -e

domain="${DOMAIN:?DOMAIN is required}"
cert_dir="/etc/letsencrypt/live/$domain"

if [ ! -f "$cert_dir/fullchain.pem" ] || [ ! -f "$cert_dir/privkey.pem" ]; then
  mkdir -p "$cert_dir"

  openssl req -x509 -nodes -newkey rsa:2048 -days 30 \
    -subj "/CN=$domain" \
    -keyout "$cert_dir/privkey.pem" \
    -out "$cert_dir/fullchain.pem" >/dev/null 2>&1

  echo "Created a temporary self-signed certificate for $domain"
fi

FROM postgres:17

COPY --chmod=0644 postgres/schema.sql /docker-entrypoint-initdb.d/001-schema.sql

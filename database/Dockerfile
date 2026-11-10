FROM postgres:17

COPY --chmod=0644 src/main/resources/database/schema.sql /docker-entrypoint-initdb.d/001-schema.sql

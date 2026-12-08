# Imagen del servidor de Vitrina POS.
# Se construye después de compilar: ./gradlew :server:installDist  (lo hace el flujo de GitHub)
FROM eclipse-temurin:17-jre-jammy
# pg_dump (copias de la base central) debe ser de la misma versión que la base (PostgreSQL 16) o más nueva: el de
# Ubuntu 22.04 es el 14 y falla. Se instala el cliente 16 del repositorio oficial de PostgreSQL (PGDG).
RUN apt-get update && apt-get install -y --no-install-recommends curl ca-certificates \
 && install -d /usr/share/postgresql-common/pgdg \
 && curl -fsSL -o /usr/share/postgresql-common/pgdg/apt.postgresql.org.asc https://www.postgresql.org/media/keys/ACCC4CF8.asc \
 && . /etc/os-release \
 && echo "deb [signed-by=/usr/share/postgresql-common/pgdg/apt.postgresql.org.asc] https://apt.postgresql.org/pub/repos/apt ${VERSION_CODENAME}-pgdg main" > /etc/apt/sources.list.d/pgdg.list \
 && apt-get update && apt-get install -y --no-install-recommends postgresql-client-16 \
 && pg_dump --version | grep -q ' 16\.' \
 && rm -rf /var/lib/apt/lists/*
RUN useradd --system --uid 10001 --home /app vitrina && mkdir -p /datos && chown vitrina /datos
COPY build/install/vitrina-server /app
USER vitrina
ENV DATA_DIR=/datos PORT=8080
EXPOSE 8080
HEALTHCHECK --interval=30s --timeout=5s CMD curl -fs http://127.0.0.1:8080/salud || exit 1
ENTRYPOINT ["/app/bin/vitrina-server"]

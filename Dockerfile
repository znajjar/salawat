# Stage 1: Build Salawat PWA static bundle
FROM node:22-slim AS web-builder

WORKDIR /app/web

COPY web/package.json web/package-lock.json* ./
RUN if [ -f package-lock.json ]; then npm ci; else npm install; fi

COPY web/ ./
RUN npm run build

# Stage 2: Build lightweight Rust release binary
FROM rust:1-slim-bookworm AS backend-builder

WORKDIR /app/backend

# Cache dependencies first
COPY backend/Cargo.toml backend/Cargo.lock* ./
RUN mkdir -p src && echo "fn main() {}" > src/main.rs
RUN cargo build --release && rm -rf src

# Build actual backend source
COPY backend/src ./src
RUN touch src/main.rs src/lib.rs && cargo build --release

# Stage 3: Minimal runtime image serving API + PWA
FROM debian:bookworm-slim AS runtime

RUN apt-get update \
    && apt-get install -y --no-install-recommends ca-certificates \
    && rm -rf /var/lib/apt/lists/* \
    && useradd -r -u 10001 -m salawat \
    && mkdir -p /data /app/static \
    && chown -R salawat:salawat /data

COPY --from=backend-builder /app/backend/target/release/salawat-backend /usr/local/bin/salawat-backend
COPY --from=web-builder /app/web/dist /app/static

USER salawat
WORKDIR /data

ENV HOST=0.0.0.0
ENV PORT=8080
ENV DB_PATH=/data/salawat.db
ENV STATIC_DIR=/app/static

EXPOSE 8080
VOLUME ["/data"]

CMD ["/usr/local/bin/salawat-backend"]

# Stage 1: Build lightweight release binary
FROM rust:1-slim-bookworm AS builder

WORKDIR /app

# Cache dependencies first
COPY Cargo.toml ./
RUN mkdir -p src && echo "fn main() {}" > src/main.rs
RUN cargo build --release && rm -rf src

# Build actual source
COPY src ./src
RUN touch src/main.rs && cargo build --release

# Stage 2: Minimal runtime image
FROM debian:bookworm-slim AS runtime

RUN apt-get update \
    && apt-get install -y --no-install-recommends ca-certificates \
    && rm -rf /var/lib/apt/lists/* \
    && useradd -r -u 10001 -m salawat \
    && mkdir -p /data \
    && chown -R salawat:salawat /data

COPY --from=builder /app/target/release/salawat-backend /usr/local/bin/salawat-backend

USER salawat
WORKDIR /data

ENV HOST=0.0.0.0
ENV PORT=8080
ENV DB_PATH=/data/salawat.db

EXPOSE 8080
VOLUME ["/data"]

CMD ["/usr/local/bin/salawat-backend"]

use std::net::SocketAddr;

use tokio::net::TcpListener;
use tracing_subscriber::{layer::SubscriberExt, util::SubscriberInitExt};

use salawat_backend::build_app_state;
use salawat_backend::config::Config;
use salawat_backend::db::Db;
use salawat_backend::reminders::spawn_reminder_scheduler;
use salawat_backend::routes::build_router;

#[tokio::main]
async fn main() {
    tracing_subscriber::registry()
        .with(
            tracing_subscriber::EnvFilter::try_from_default_env()
                .unwrap_or_else(|_| "salawat_backend=info,tower_http=info".into()),
        )
        .with(tracing_subscriber::fmt::layer())
        .init();

    let config = Config::from_env();
    let db = Db::open(&config.db_path).expect("Failed to open SQLite database");

    let addr: SocketAddr = format!("{}:{}", config.host, config.port)
        .parse()
        .expect("Invalid HOST/PORT bind address");

    let state = build_app_state(db, config);

    tracing::info!(
        %addr,
        db_path = %state.config.db_path,
        auth_mode = state.config.auth.effective_mode().as_str(),
        auth_verifier = state
            .token_verifier
            .as_deref()
            .map(|v| v.verifier_name())
            .unwrap_or("none"),
        google_auth = state.config.google_client_id.is_some(),
        dev_auth = state.config.allow_dev_auth,
        static_dir = ?state.config.static_dir,
        "Starting Salawat backend"
    );

    let scheduler_handle = spawn_reminder_scheduler(state.clone());
    let app = build_router(state);

    let listener = TcpListener::bind(addr)
        .await
        .expect("Failed to bind TCP listener");

    axum::serve(listener, app)
        .with_graceful_shutdown(shutdown_signal())
        .await
        .expect("Server error");

    scheduler_handle.abort();
}

async fn shutdown_signal() {
    let _ = tokio::signal::ctrl_c().await;
    tracing::info!("Shutdown signal received");
}

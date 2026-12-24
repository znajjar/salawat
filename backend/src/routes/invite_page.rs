use axum::{
    extract::{Path, State},
    http::StatusCode,
    response::Html,
};
use chrono::Utc;
use rusqlite::OptionalExtension;

use crate::error::AppError;
use crate::routes::groups::url_encode;
use crate::routes::AppState;

fn html_escape(input: &str) -> String {
    let mut out = String::with_capacity(input.len());
    for ch in input.chars() {
        match ch {
            '&' => out.push_str("&amp;"),
            '<' => out.push_str("&lt;"),
            '>' => out.push_str("&gt;"),
            '"' => out.push_str("&quot;"),
            '\'' => out.push_str("&#39;"),
            _ => out.push(ch),
        }
    }
    out
}

pub async fn invite_landing(
    State(state): State<AppState>,
    Path(code): Path<String>,
) -> Result<(StatusCode, Html<String>), AppError> {
    let normalized = code.trim().to_ascii_uppercase();
    let now = Utc::now();

    let info = state.db.with_conn(|conn| {
        let row: Option<(String, String, Option<String>, Option<i64>, i64, i64)> = conn
            .query_row(
                "SELECT g.name, gi.role, gi.expires_at, gi.max_uses, gi.uses, gi.revoked
                 FROM group_invites gi
                 JOIN groups g ON g.id = gi.group_id
                 WHERE UPPER(gi.code) = ?1",
                rusqlite::params![normalized],
                |r| {
                    Ok((
                        r.get(0)?,
                        r.get(1)?,
                        r.get(2)?,
                        r.get(3)?,
                        r.get(4)?,
                        r.get(5)?,
                    ))
                },
            )
            .optional()?;
        Ok(row)
    })?;

    let pwa_base = state
        .config
        .pwa_base_url
        .as_deref()
        .map(|s| s.trim().trim_end_matches('/'))
        .filter(|s| !s.is_empty());

    let (status, title, subtitle, app_link, show_actions) = match info {
        None => (
            StatusCode::NOT_FOUND,
            "Invite Not Found".to_string(),
            "This invite link does not exist or may have been mistyped.".to_string(),
            String::new(),
            false,
        ),
        Some((group_name, invite_role, expires_at, max_uses, uses, revoked)) => {
            let is_spectator = invite_role.eq_ignore_ascii_case("spectator");
            let expired = expires_at
                .as_deref()
                .and_then(|s| chrono::DateTime::parse_from_rfc3339(s).ok())
                .map(|dt| dt.with_timezone(&Utc) < now)
                .unwrap_or(false);
            let maxed = max_uses.map(|m| uses >= m).unwrap_or(false);

            if revoked != 0 || expired || maxed {
                let expired_title = if is_spectator {
                    format!("Spectator Invite to {}", html_escape(&group_name))
                } else {
                    format!("Invite to {}", html_escape(&group_name))
                };
                let expired_msg = if is_spectator {
                    "This spectator invite link has expired or reached its usage limit. Ask the group admin for a fresh link."
                } else {
                    "This invite link has expired or reached its usage limit. Ask the group admin for a fresh link."
                };
                (
                    StatusCode::GONE,
                    expired_title,
                    expired_msg.to_string(),
                    String::new(),
                    false,
                )
            } else {
                let encoded_server = url_encode(state.config.effective_pwa_base_url());
                let link = format!("salawat://join?code={normalized}&server={encoded_server}");
                let (valid_title, prompt) = if is_spectator {
                    let msg = if pwa_base.is_some() {
                        "You're invited to watch this group's prayer progress in read-only Spectator Mode without competing. Tap below to open in the Salawat web app on iPhone, iPad, or desktop, or launch the Salawat Android app."
                    } else {
                        "You're invited to watch this group's prayer progress in read-only Spectator Mode without competing. Tap below to open in the Salawat Android app, or paste the invite code directly inside the app."
                    };
                    (format!("Watch {} as a Spectator", html_escape(&group_name)), msg)
                } else {
                    let msg = if pwa_base.is_some() {
                        "Tap below to open this invitation in the Salawat web app on iPhone, iPad, or desktop, or launch the Salawat Android app."
                    } else {
                        "Tap below to open this invitation in the Salawat Android app, or paste the invite code directly inside the app."
                    };
                    (format!("Join {}", html_escape(&group_name)), msg)
                };
                (
                    StatusCode::OK,
                    valid_title,
                    prompt.to_string(),
                    link,
                    true,
                )
            }
        }
    };

    let actions_html = if show_actions {
        let buttons_html = if let Some(base) = pwa_base {
            let web_link = format!("{base}/join/{normalized}");
            format!(
                r#"<div class="actions">
                 <a class="btn" href="{web_link}">Open in Salawat Web (iPhone / iPad)</a>
                 <a class="btn btn-secondary" href="{app_link}">Open in Salawat Android App</a>
               </div>"#,
                web_link = html_escape(&web_link),
                app_link = html_escape(&app_link),
            )
        } else {
            format!(
                r#"<a class="btn" href="{app_link}">Open in Salawat App</a>"#,
                app_link = html_escape(&app_link),
            )
        };

        format!(
            r#"{buttons_html}
               <div class="code-box">
                 <div class="label">Invite Code</div>
                 <div class="code">{code}</div>
                 <div class="label" style="margin-top:12px;">Server URL</div>
                 <div class="server">{server}</div>
               </div>"#,
            buttons_html = buttons_html,
            code = html_escape(&normalized),
            server = html_escape(&state.config.public_base_url),
        )
    } else {
        String::new()
    };

    let html = format!(
        r#"<!doctype html>
<html lang="en">
<head>
  <meta charset="utf-8" />
  <meta name="viewport" content="width=device-width, initial-scale=1" />
  <meta name="color-scheme" content="light dark" />
  <title>{title} - Salawat</title>
  <style>
    :root {{
      --bg: #f6faf8;
      --fg: #141e1b;
      --card: #ffffff;
      --shadow: rgba(0, 0, 0, 0.08);
      --primary: #0f6b56;
      --on-primary: #ffffff;
      --secondary-bg: #e3f1ec;
      --secondary-fg: #0b5242;
      --secondary-border: #bddbd1;
      --muted: #3e4e48;
      --code-bg: #ecf2ef;
      --label: #586963;
    }}
    @media (prefers-color-scheme: dark) {{
      :root {{
        --bg: #0f1513;
        --fg: #e0e7e4;
        --card: #171e1b;
        --shadow: rgba(0, 0, 0, 0.35);
        --primary: #6cd9bc;
        --on-primary: #00382b;
        --secondary-bg: #1e2d28;
        --secondary-fg: #a4e8d5;
        --secondary-border: #2f4a41;
        --muted: #bcc9c3;
        --code-bg: #26302b;
        --label: #9fb0a9;
      }}
    }}
    body {{ font-family: system-ui, -apple-system, sans-serif; background:var(--bg); color:var(--fg); margin:0; padding:24px; display:flex; justify-content:center; align-items:center; min-height:100vh; }}
    .card {{ background:var(--card); border-radius:16px; padding:28px; max-width:420px; width:100%; box-shadow:0 8px 30px var(--shadow); text-align:center; }}
    h1 {{ margin:0 0 10px; font-size:24px; color:var(--primary); }}
    p {{ margin:0 0 22px; color:var(--muted); line-height:1.5; }}
    .actions {{ display:flex; flex-direction:column; gap:10px; }}
    .btn {{ display:inline-block; background:var(--primary); color:var(--on-primary); text-decoration:none; padding:14px 22px; border-radius:12px; font-weight:600; font-size:16px; box-sizing:border-box; }}
    .actions .btn {{ display:block; width:100%; }}
    .btn-secondary {{ background:var(--secondary-bg); color:var(--secondary-fg); border:1px solid var(--secondary-border); }}
    .code-box {{ margin-top:22px; background:var(--code-bg); border-radius:12px; padding:14px; }}
    .label {{ font-size:12px; text-transform:uppercase; letter-spacing:0.06em; color:var(--label); }}
    .code {{ font-family: monospace; font-size:22px; font-weight:700; letter-spacing:0.12em; margin-top:4px; }}
    .server {{ font-family: monospace; font-size:13px; word-break:break-all; margin-top:4px; }}
  </style>
</head>
<body>
  <div class="card">
    <h1>{title}</h1>
    <p>{subtitle}</p>
    {actions_html}
  </div>
</body>
</html>"#
    );

    Ok((status, Html(html)))
}

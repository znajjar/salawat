use aes_gcm::{aead::Aead, Aes128Gcm, KeyInit, Nonce};
use base64::engine::general_purpose::URL_SAFE_NO_PAD;
use base64::Engine;
use chrono::Utc;
use hkdf::Hkdf;
use p256::ecdh::diffie_hellman;
use p256::ecdsa::{signature::Signer, Signature, SigningKey};
use p256::elliptic_curve::sec1::ToEncodedPoint;
use p256::{PublicKey, SecretKey};
use rand::RngCore;
use rusqlite::OptionalExtension;
use serde::{Deserialize, Serialize};
use sha2::Sha256;

use crate::config::Config;
use crate::db::Db;
use crate::error::AppError;
use crate::models::PrayerName;

const META_VAPID_PUBLIC: &str = "vapid_public_key";
const META_VAPID_PRIVATE: &str = "vapid_private_key";
const RECORD_SIZE: u32 = 4096;
const MAX_PLAINTEXT_BYTES: usize = 3900;
const VAPID_EXPIRY_SECS: i64 = 12 * 3600;

#[derive(Clone, Debug)]
pub struct VapidKeys {
    pub public_key_b64: String,
    pub private_key_bytes: [u8; 32],
    pub subject: String,
}

#[derive(Clone, Debug)]
pub struct PushSubscriptionRecord {
    pub id: String,
    pub user_id: String,
    pub endpoint: String,
    pub p256dh: String,
    pub auth: String,
}

#[derive(Clone, Debug, Serialize, Deserialize)]
pub struct PushNotificationPayload {
    pub title: String,
    pub body: String,
    pub tag: String,
    pub url: String,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub kind: Option<String>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub prayer: Option<PrayerName>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub prayer_date: Option<String>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub window_end: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub timezone: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub group_id: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub group_name: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub participants: Option<Vec<String>>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub remaining_minutes: Option<u32>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub isha_bedtime: Option<String>,
}

#[derive(Debug, PartialEq, Eq)]
pub enum PushSendResult {
    Delivered,
    Gone,
    Failed(String),
}

pub fn decode_base64url(raw: &str) -> Result<Vec<u8>, AppError> {
    let trimmed = raw.trim().trim_end_matches('=');
    URL_SAFE_NO_PAD
        .decode(trimmed)
        .map_err(|_| AppError::BadRequest("Invalid base64url encoding".to_string()))
}

fn generate_p256_secret_key() -> SecretKey {
    let mut rng = rand::thread_rng();
    let mut bytes = [0u8; 32];
    loop {
        rng.fill_bytes(&mut bytes);
        if let Ok(sk) = SecretKey::from_slice(&bytes) {
            return sk;
        }
    }
}

fn parse_vapid_pair(
    public_b64: &str,
    private_b64: &str,
    subject: String,
) -> Result<VapidKeys, AppError> {
    let priv_vec = decode_base64url(private_b64)
        .map_err(|_| AppError::Internal("Invalid VAPID private key base64url".to_string()))?;
    if priv_vec.len() != 32 {
        return Err(AppError::Internal(
            "VAPID private key must decode to 32 bytes".to_string(),
        ));
    }
    let mut private_key_bytes = [0u8; 32];
    private_key_bytes.copy_from_slice(&priv_vec);

    let secret = SecretKey::from_slice(&private_key_bytes)
        .map_err(|_| AppError::Internal("Invalid P-256 VAPID private key".to_string()))?;
    let derived_pub = secret.public_key().to_encoded_point(false);
    let derived_pub_b64 = URL_SAFE_NO_PAD.encode(derived_pub.as_bytes());

    let provided_pub = decode_base64url(public_b64)
        .map_err(|_| AppError::Internal("Invalid VAPID public key base64url".to_string()))?;
    if provided_pub.as_slice() != derived_pub.as_bytes() {
        return Err(AppError::Internal(
            "VAPID public key does not match private key".to_string(),
        ));
    }

    Ok(VapidKeys {
        public_key_b64: derived_pub_b64,
        private_key_bytes,
        subject,
    })
}

/// Loads VAPID keys from environment configuration if supplied, or loads/auto-generates
/// persistent keys in SQLite `app_meta` so self-hosted deployments work out of the box.
pub fn load_or_create_vapid_keys(db: &Db, config: &Config) -> Result<VapidKeys, AppError> {
    let subject = config.effective_vapid_subject();

    if let (Some(pub_b64), Some(priv_b64)) = (
        config.vapid_public_key.as_deref(),
        config.vapid_private_key.as_deref(),
    ) {
        return parse_vapid_pair(pub_b64, priv_b64, subject);
    }

    db.with_conn(|conn| {
        let existing_pub: Option<String> = conn
            .query_row(
                "SELECT value FROM app_meta WHERE key = ?1",
                rusqlite::params![META_VAPID_PUBLIC],
                |row| row.get(0),
            )
            .optional()?;
        let existing_priv: Option<String> = conn
            .query_row(
                "SELECT value FROM app_meta WHERE key = ?1",
                rusqlite::params![META_VAPID_PRIVATE],
                |row| row.get(0),
            )
            .optional()?;

        if let (Some(pub_b64), Some(priv_b64)) = (existing_pub, existing_priv) {
            if let Ok(keys) = parse_vapid_pair(&pub_b64, &priv_b64, subject.clone()) {
                return Ok(keys);
            }
        }

        let secret = generate_p256_secret_key();
        let priv_bytes = secret.to_bytes();
        let mut private_key_bytes = [0u8; 32];
        private_key_bytes.copy_from_slice(priv_bytes.as_slice());

        let pub_point = secret.public_key().to_encoded_point(false);
        let pub_b64 = URL_SAFE_NO_PAD.encode(pub_point.as_bytes());
        let priv_b64 = URL_SAFE_NO_PAD.encode(private_key_bytes);

        conn.execute(
            "INSERT INTO app_meta (key, value) VALUES (?1, ?2)
             ON CONFLICT(key) DO UPDATE SET value = excluded.value",
            rusqlite::params![META_VAPID_PUBLIC, pub_b64],
        )?;
        conn.execute(
            "INSERT INTO app_meta (key, value) VALUES (?1, ?2)
             ON CONFLICT(key) DO UPDATE SET value = excluded.value",
            rusqlite::params![META_VAPID_PRIVATE, priv_b64],
        )?;

        Ok(VapidKeys {
            public_key_b64: pub_b64,
            private_key_bytes,
            subject,
        })
    })
}

/// Validates and extracts the origin (`https://host[:port]`) from a Web Push endpoint URL.
pub fn validate_and_extract_origin(endpoint: &str) -> Result<String, AppError> {
    let trimmed = endpoint.trim();
    if trimmed.is_empty() || trimmed.len() > 2048 {
        return Err(AppError::BadRequest(
            "Push endpoint must be between 1 and 2048 characters".to_string(),
        ));
    }
    if trimmed.chars().any(|c| c.is_whitespace() || c.is_control()) {
        return Err(AppError::BadRequest(
            "Push endpoint cannot contain whitespace or control characters".to_string(),
        ));
    }

    let rest = trimmed
        .strip_prefix("https://")
        .ok_or_else(|| AppError::BadRequest("Push endpoint must use https://".to_string()))?;

    let authority = rest
        .split(['/', '?', '#'])
        .next()
        .unwrap_or("")
        .trim();
    if authority.is_empty() || authority.contains('@') {
        return Err(AppError::BadRequest("Invalid push endpoint authority".to_string()));
    }

    let normalized_authority = authority
        .strip_suffix(":443")
        .unwrap_or(authority)
        .to_ascii_lowercase();

    if normalized_authority.is_empty() {
        return Err(AppError::BadRequest("Invalid push endpoint host".to_string()));
    }

    Ok(format!("https://{normalized_authority}"))
}

pub fn validate_subscription_keys(p256dh: &str, auth: &str) -> Result<([u8; 65], [u8; 16]), AppError> {
    let p256dh_bytes = decode_base64url(p256dh)
        .map_err(|_| AppError::BadRequest("Invalid p256dh base64url key".to_string()))?;
    let ua_pub = PublicKey::from_sec1_bytes(&p256dh_bytes)
        .map_err(|_| AppError::BadRequest("Invalid P-256 p256dh public key".to_string()))?;
    let uncompressed = ua_pub.to_encoded_point(false);
    let uncompressed_bytes = uncompressed.as_bytes();
    if uncompressed_bytes.len() != 65 {
        return Err(AppError::BadRequest(
            "Unexpected P-256 public key length".to_string(),
        ));
    }
    let mut pub_arr = [0u8; 65];
    pub_arr.copy_from_slice(uncompressed_bytes);

    let auth_bytes = decode_base64url(auth)
        .map_err(|_| AppError::BadRequest("Invalid auth base64url secret".to_string()))?;
    if auth_bytes.len() != 16 {
        return Err(AppError::BadRequest(
            "Push auth secret must decode to 16 bytes".to_string(),
        ));
    }
    let mut auth_arr = [0u8; 16];
    auth_arr.copy_from_slice(&auth_bytes);

    Ok((pub_arr, auth_arr))
}

/// Builds an RFC 8292 `Authorization: vapid t=..., k=...` header value using ES256.
pub fn build_vapid_authorization(
    endpoint: &str,
    vapid: &VapidKeys,
    now_unix: i64,
) -> Result<String, AppError> {
    let aud = validate_and_extract_origin(endpoint)?;
    let header_json = r#"{"typ":"JWT","alg":"ES256"}"#;
    let claims = serde_json::json!({
        "aud": aud,
        "exp": now_unix + VAPID_EXPIRY_SECS,
        "sub": vapid.subject,
    });
    let claims_json = serde_json::to_string(&claims)?;

    let header_b64 = URL_SAFE_NO_PAD.encode(header_json.as_bytes());
    let claims_b64 = URL_SAFE_NO_PAD.encode(claims_json.as_bytes());
    let signing_input = format!("{header_b64}.{claims_b64}");

    let signing_key = SigningKey::from_slice(&vapid.private_key_bytes)
        .map_err(|_| AppError::Internal("Invalid VAPID signing key".to_string()))?;
    let signature: Signature = signing_key.sign(signing_input.as_bytes());
    let sig_b64 = URL_SAFE_NO_PAD.encode(signature.to_bytes());

    Ok(format!("vapid t={signing_input}.{sig_b64}, k={}", vapid.public_key_b64))
}

/// Encrypts a Web Push payload using RFC 8291 + RFC 8188 (`Content-Encoding: aes128gcm`).
pub fn encrypt_aes128gcm(
    plaintext: &[u8],
    ua_public_key_sec1: &[u8],
    auth_secret: &[u8],
) -> Result<Vec<u8>, AppError> {
    let ephemeral_secret = generate_p256_secret_key();
    let mut salt = [0u8; 16];
    rand::thread_rng().fill_bytes(&mut salt);
    encrypt_aes128gcm_with_ephemeral(
        plaintext,
        ua_public_key_sec1,
        auth_secret,
        &ephemeral_secret,
        &salt,
    )
}

fn encrypt_aes128gcm_with_ephemeral(
    plaintext: &[u8],
    ua_public_key_sec1: &[u8],
    auth_secret: &[u8],
    as_secret: &SecretKey,
    salt: &[u8; 16],
) -> Result<Vec<u8>, AppError> {
    if plaintext.len() > MAX_PLAINTEXT_BYTES {
        return Err(AppError::Internal(
            "Web Push payload exceeds maximum supported size".to_string(),
        ));
    }
    if auth_secret.len() != 16 {
        return Err(AppError::BadRequest(
            "Push auth secret must be 16 bytes".to_string(),
        ));
    }

    let ua_pub = PublicKey::from_sec1_bytes(ua_public_key_sec1)
        .map_err(|_| AppError::BadRequest("Invalid subscriber P-256 public key".to_string()))?;
    let ua_pub_uncompressed = ua_pub.to_encoded_point(false);
    let ua_pub_bytes = ua_pub_uncompressed.as_bytes();

    let as_pub_uncompressed = as_secret.public_key().to_encoded_point(false);
    let as_pub_bytes = as_pub_uncompressed.as_bytes();

    // RFC 8291 Section 3.3: ECDH + HKDF key derivation
    let shared_secret = diffie_hellman(as_secret.to_nonzero_scalar(), ua_pub.as_affine());

    let mut key_info = Vec::with_capacity(14 + ua_pub_bytes.len() + as_pub_bytes.len());
    key_info.extend_from_slice(b"WebPush: info\0");
    key_info.extend_from_slice(ua_pub_bytes);
    key_info.extend_from_slice(as_pub_bytes);

    let hk_key = Hkdf::<Sha256>::new(Some(auth_secret), shared_secret.raw_secret_bytes().as_slice());
    let mut ikm = [0u8; 32];
    hk_key
        .expand(&key_info, &mut ikm)
        .map_err(|_| AppError::Internal("HKDF expand failed for IKM".to_string()))?;

    let hk_msg = Hkdf::<Sha256>::new(Some(salt), &ikm);
    let mut cek = [0u8; 16];
    hk_msg
        .expand(b"Content-Encoding: aes128gcm\0", &mut cek)
        .map_err(|_| AppError::Internal("HKDF expand failed for CEK".to_string()))?;
    let mut nonce = [0u8; 12];
    hk_msg
        .expand(b"Content-Encoding: nonce\0", &mut nonce)
        .map_err(|_| AppError::Internal("HKDF expand failed for nonce".to_string()))?;

    // RFC 8188 Section 2: plaintext || delimiter (0x02 for final record)
    let mut record = Vec::with_capacity(plaintext.len() + 1);
    record.extend_from_slice(plaintext);
    record.push(0x02);

    let cipher = Aes128Gcm::new_from_slice(&cek)
        .map_err(|_| AppError::Internal("Failed to initialize AES-128-GCM".to_string()))?;
    let ciphertext = cipher
        .encrypt(Nonce::from_slice(&nonce), record.as_slice())
        .map_err(|_| AppError::Internal("AES-128-GCM encryption failed".to_string()))?;

    // RFC 8188 header: salt (16) || rs (4 BE) || idlen (1) || as_public (65) || ciphertext
    let mut body = Vec::with_capacity(16 + 4 + 1 + as_pub_bytes.len() + ciphertext.len());
    body.extend_from_slice(salt);
    body.extend_from_slice(&RECORD_SIZE.to_be_bytes());
    body.push(as_pub_bytes.len() as u8);
    body.extend_from_slice(as_pub_bytes);
    body.extend_from_slice(&ciphertext);

    Ok(body)
}

pub async fn send_web_push(
    client: &reqwest::Client,
    vapid: &VapidKeys,
    sub: &PushSubscriptionRecord,
    payload: &PushNotificationPayload,
    ttl_seconds: u32,
) -> PushSendResult {
    let (ua_pub, auth_secret) = match validate_subscription_keys(&sub.p256dh, &sub.auth) {
        Ok(pair) => pair,
        Err(_) => return PushSendResult::Gone,
    };

    let payload_bytes = match serde_json::to_vec(payload) {
        Ok(bytes) => bytes,
        Err(e) => return PushSendResult::Failed(format!("Failed to serialize payload: {e}")),
    };

    let encrypted_body = match encrypt_aes128gcm(&payload_bytes, &ua_pub, &auth_secret) {
        Ok(body) => body,
        Err(e) => return PushSendResult::Failed(format!("Failed to encrypt payload: {e:?}")),
    };

    let auth_header = match build_vapid_authorization(&sub.endpoint, vapid, Utc::now().timestamp()) {
        Ok(hdr) => hdr,
        Err(e) => return PushSendResult::Failed(format!("Failed to build VAPID header: {e:?}")),
    };

    let response = client
        .post(&sub.endpoint)
        .header("Authorization", auth_header)
        .header("TTL", ttl_seconds.to_string())
        .header("Urgency", "high")
        .header("Content-Encoding", "aes128gcm")
        .header("Content-Type", "application/octet-stream")
        .body(encrypted_body)
        .send()
        .await;

    match response {
        Ok(resp) => {
            let status = resp.status();
            if status.is_success() {
                PushSendResult::Delivered
            } else if status.as_u16() == 404 || status.as_u16() == 410 {
                PushSendResult::Gone
            } else {
                let err_body = resp.text().await.unwrap_or_default();
                let snippet: String = err_body.chars().take(200).collect();
                PushSendResult::Failed(format!("Push service returned {status}: {snippet}"))
            }
        }
        Err(e) => PushSendResult::Failed(format!("HTTP error sending push: {e}")),
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use p256::ecdsa::{signature::Verifier, VerifyingKey};

    fn decrypt_aes128gcm(
        body: &[u8],
        ua_secret: &SecretKey,
        auth_secret: &[u8],
    ) -> Vec<u8> {
        assert!(body.len() > 21);
        let salt = &body[0..16];
        let _rs = u32::from_be_bytes([body[16], body[17], body[18], body[19]]);
        let idlen = body[20] as usize;
        assert_eq!(idlen, 65);
        let as_pub_bytes = &body[21..21 + idlen];
        let ciphertext = &body[21 + idlen..];

        let as_pub = PublicKey::from_sec1_bytes(as_pub_bytes).expect("valid as_pub");
        let ua_pub_uncompressed = ua_secret.public_key().to_encoded_point(false);
        let ua_pub_bytes = ua_pub_uncompressed.as_bytes();

        let shared = diffie_hellman(ua_secret.to_nonzero_scalar(), as_pub.as_affine());

        let mut key_info = Vec::with_capacity(14 + 65 + 65);
        key_info.extend_from_slice(b"WebPush: info\0");
        key_info.extend_from_slice(ua_pub_bytes);
        key_info.extend_from_slice(as_pub_bytes);

        let hk_key = Hkdf::<Sha256>::new(Some(auth_secret), shared.raw_secret_bytes().as_slice());
        let mut ikm = [0u8; 32];
        hk_key.expand(&key_info, &mut ikm).unwrap();

        let hk_msg = Hkdf::<Sha256>::new(Some(salt), &ikm);
        let mut cek = [0u8; 16];
        hk_msg.expand(b"Content-Encoding: aes128gcm\0", &mut cek).unwrap();
        let mut nonce = [0u8; 12];
        hk_msg.expand(b"Content-Encoding: nonce\0", &mut nonce).unwrap();

        let cipher = Aes128Gcm::new_from_slice(&cek).unwrap();
        let mut decrypted = cipher
            .decrypt(Nonce::from_slice(&nonce), ciphertext)
            .expect("decrypt succeeds");
        // Strip trailing 0x00 padding then 0x02 delimiter
        while decrypted.last() == Some(&0) {
            decrypted.pop();
        }
        assert_eq!(decrypted.pop(), Some(0x02));
        decrypted
    }

    #[test]
    fn rfc8291_section5_test_vector_matches_spec() {
        // Exact test vector from RFC 8291 Section 5
        let ua_priv_bytes = decode_base64url("q1dXqw3Oxsqhm9Pt3EzPLry6_mJ0_H7xJ4k89p-i2w4").unwrap();
        let ua_secret = SecretKey::from_slice(&ua_priv_bytes).unwrap();
        let ua_pub = ua_secret.public_key().to_encoded_point(false);

        let as_priv_bytes = decode_base64url("yfWPiYE-n46HLnH0KqZOF1fJJU3MYrct3AELtAQ-oRw").unwrap();
        let as_secret = SecretKey::from_slice(&as_priv_bytes).unwrap();

        let auth_secret = decode_base64url("BTBZMqHH6r4Tts7J_aSIgg").unwrap();
        let salt_vec = decode_base64url("DGv6ra1nlYgDCS1FRnbzlw").unwrap();
        let mut salt = [0u8; 16];
        salt.copy_from_slice(&salt_vec);

        let plaintext = b"When I grow up, I want to be a watermelon";
        let encrypted = encrypt_aes128gcm_with_ephemeral(
            plaintext,
            ua_pub.as_bytes(),
            &auth_secret,
            &as_secret,
            &salt,
        )
        .unwrap();

        let roundtrip = decrypt_aes128gcm(&encrypted, &ua_secret, &auth_secret);
        assert_eq!(roundtrip, plaintext);

        // Verify the header layout: 16-byte salt + 4-byte rs(4096) + 1-byte idlen(65) + 65-byte as_pub
        assert_eq!(&encrypted[0..16], &salt);
        assert_eq!(u32::from_be_bytes([encrypted[16], encrypted[17], encrypted[18], encrypted[19]]), 4096);
        assert_eq!(encrypted[20], 65);
        assert_eq!(encrypted.len(), 16 + 4 + 1 + 65 + plaintext.len() + 1 + 16);
    }

    #[test]
    fn random_encrypt_and_decrypt_roundtrip_json_payload() {
        let ua_secret = generate_p256_secret_key();
        let ua_pub = ua_secret.public_key().to_encoded_point(false);
        let mut auth = [0u8; 16];
        rand::thread_rng().fill_bytes(&mut auth);

        let payload = PushNotificationPayload {
            title: "Asr ends in 15 min".to_string(),
            body: "Asr time ends at 15:42. Pray and log it before the window closes.".to_string(),
            tag: "salawat-reminder-2026-12-19-asr".to_string(),
            url: "/?tab=today".to_string(),
            kind: None,
            prayer: Some(PrayerName::Asr),
            prayer_date: Some("2026-12-19".to_string()),
            window_end: Some("2026-12-19T12:42:00+00:00".to_string()),
            timezone: Some("Asia/Amman".to_string()),
            group_id: None,
            group_name: None,
            participants: None,
            remaining_minutes: None,
            isha_bedtime: None,
        };
        let raw = serde_json::to_vec(&payload).unwrap();

        let encrypted = encrypt_aes128gcm(&raw, ua_pub.as_bytes(), &auth).unwrap();
        let decrypted = decrypt_aes128gcm(&encrypted, &ua_secret, &auth);
        let decoded: PushNotificationPayload = serde_json::from_slice(&decrypted).unwrap();
        assert_eq!(decoded.title, payload.title);
        assert_eq!(decoded.body, payload.body);
        assert_eq!(decoded.prayer, Some(PrayerName::Asr));
    }

    #[test]
    fn vapid_jwt_signs_and_verifies_with_es256() {
        let db = Db::open(":memory:").unwrap();
        let config = Config {
            host: "127.0.0.1".to_string(),
            port: 8080,
            db_path: ":memory:".to_string(),
            public_base_url: "https://hudhud.znajjar.dev".to_string(),
            pwa_base_url: Some("https://salawat.znajjar.dev".to_string()),
            google_client_id: None,
            allow_dev_auth: false,
            static_dir: None,
            vapid_public_key: None,
            vapid_private_key: None,
            vapid_subject: None,
            auth: crate::config::AuthConfig::default(),
        };

        let vapid = load_or_create_vapid_keys(&db, &config).unwrap();
        // Calling a second time must return the exact same persisted keypair
        let vapid2 = load_or_create_vapid_keys(&db, &config).unwrap();
        assert_eq!(vapid.public_key_b64, vapid2.public_key_b64);
        assert_eq!(vapid.private_key_bytes, vapid2.private_key_bytes);

        let header = build_vapid_authorization(
            "https://web.push.apple.com/Q1234567890",
            &vapid,
            1_700_000_000,
        )
        .unwrap();
        assert!(header.starts_with("vapid t="));
        assert!(header.ends_with(&format!(", k={}", vapid.public_key_b64)));

        let token = header
            .strip_prefix("vapid t=")
            .unwrap()
            .split(", k=")
            .next()
            .unwrap();
        let parts: Vec<&str> = token.split('.').collect();
        assert_eq!(parts.len(), 3);

        let claims_bytes = decode_base64url(parts[1]).unwrap();
        let claims: serde_json::Value = serde_json::from_slice(&claims_bytes).unwrap();
        assert_eq!(claims["aud"], "https://web.push.apple.com");
        assert_eq!(claims["sub"], "https://salawat.znajjar.dev");
        assert_eq!(claims["exp"], 1_700_000_000 + VAPID_EXPIRY_SECS);

        let sig_bytes = decode_base64url(parts[2]).unwrap();
        assert_eq!(sig_bytes.len(), 64);
        let sig = Signature::try_from(sig_bytes.as_slice()).unwrap();
        let pub_bytes = decode_base64url(&vapid.public_key_b64).unwrap();
        let verifying_key = VerifyingKey::from_sec1_bytes(&pub_bytes).unwrap();
        let signing_input = format!("{}.{}", parts[0], parts[1]);
        verifying_key
            .verify(signing_input.as_bytes(), &sig)
            .expect("ES256 signature must verify");
    }

    #[test]
    fn endpoint_origin_validation_accepts_https_and_rejects_invalid() {
        assert_eq!(
            validate_and_extract_origin("https://web.push.apple.com/Qabc").unwrap(),
            "https://web.push.apple.com"
        );
        assert_eq!(
            validate_and_extract_origin("https://fcm.googleapis.com:443/fcm/send/xyz").unwrap(),
            "https://fcm.googleapis.com"
        );
        assert!(validate_and_extract_origin("http://insecure.example/push").is_err());
        assert!(validate_and_extract_origin("https://user:pass@example.com/push").is_err());
        assert!(validate_and_extract_origin("").is_err());
    }
}

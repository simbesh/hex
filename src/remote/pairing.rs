//! Remote machines: another device (an iPhone, another Hex) pairs with this
//! Hex once and then sends it recordings to transcribe and clean up.
//!
//! Pairing follows T3 Code: `hex remote pair` prints a one-time code that is
//! valid for five minutes; the device trades it once for a long-lived token
//! (`POST /pair` on the remote listener). Only SHA-256 hashes of codes and
//! tokens are stored, in `remote.json` (0600) in the support directory, so
//! the CLI and the running app share it. Revoking a device removes its token.

use std::fs;
use std::path::PathBuf;

use color_eyre::eyre::{Result, WrapErr, eyre};
use serde::{Deserialize, Serialize};
use sha2::{Digest, Sha256};

use crate::desktop::events::now_ms;

/// Port of the remote listener. Loopback is the default; network access is explicit.
pub const DEFAULT_PORT: u16 = 47831;
pub const PAIRING_CODE_LIFETIME_MS: u64 = 5 * 60 * 1000;
const CODE_ALPHABET: &[u8] = b"23456789ABCDEFGHJKLMNPQRSTUVWXYZ";
const CODE_LENGTH: usize = 12;

pub fn port() -> u16 {
    std::env::var("HEX_REMOTE_PORT")
        .ok()
        .and_then(|port| port.parse().ok())
        .unwrap_or(DEFAULT_PORT)
}

/// A specific local interface, never a wildcard or public address. Encryption on an HTTP
/// listener is supplied by the person's existing VPN or HTTPS reverse proxy, not by Hex.
pub fn listen_address() -> Result<std::net::IpAddr> {
    Ok(load()?
        .listen
        .unwrap_or(std::net::Ipv4Addr::LOCALHOST.into()))
}

fn private_address(address: std::net::IpAddr) -> bool {
    match address {
        std::net::IpAddr::V4(ip) => {
            ip.is_loopback()
                || ip.is_private()
                || (ip.octets()[0] == 100 && (64..=127).contains(&ip.octets()[1]))
        }
        std::net::IpAddr::V6(ip) => ip.is_loopback() || ip.is_unique_local(),
    }
}

pub fn validate_address(address: &str) -> Result<url::Url> {
    let address = if address.contains("://") {
        address.to_owned()
    } else {
        format!("https://{address}")
    };
    let url = url::Url::parse(&address)?;
    color_eyre::eyre::ensure!(
        address.len() <= 2048
            && matches!(url.scheme(), "http" | "https")
            && url.host_str().is_some()
            && url.username().is_empty()
            && url.password().is_none()
            && url.query().is_none()
            && url.fragment().is_none()
            && matches!(url.path(), "" | "/"),
        "Use an HTTP or HTTPS server address without a path, credentials or query"
    );
    Ok(url)
}

#[derive(Clone, Debug, Default, Deserialize, Serialize)]
#[serde(rename_all = "camelCase")]
struct Store {
    machine_id: String,
    /// Whether Hex serves paired devices; `hex remote pair` turns it on.
    #[serde(default)]
    enabled: bool,
    #[serde(default)]
    devices: Vec<Device>,
    #[serde(default)]
    listen: Option<std::net::IpAddr>,
    #[serde(default)]
    pairing_codes: Vec<PairingCode>,
    #[serde(default)]
    address: Option<String>,
}

#[derive(Clone, Debug, Deserialize, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct Device {
    pub id: String,
    pub label: String,
    token_hash: String,
    pub paired_at_ms: u64,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub platform: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub last_used_at_ms: Option<u64>,
}

#[derive(Clone, Debug, Deserialize, Serialize)]
#[serde(rename_all = "camelCase")]
struct PairingCode {
    code_hash: String,
    expires_at_ms: u64,
}

pub struct Pairing {
    pub device: Device,
    pub token: String,
}

/// This machine's identity, created on first use.
pub fn machine_id() -> Result<String> {
    let id = load()?.machine_id;
    if !id.is_empty() {
        return Ok(id);
    }
    update(|_| Ok(()))?;
    Ok(load()?.machine_id)
}

/// A human name for this machine, shown on the devices that pair with it.
pub fn machine_label() -> String {
    hostname()
        .map(|name| name.trim_end_matches(".local").to_owned())
        .unwrap_or_else(|| "Hex".into())
}

/// Whether the running Hex should start the remote listener.
pub fn enabled() -> bool {
    load().is_ok_and(|store| store.enabled)
}

pub fn set_enabled(enabled: bool) -> Result<()> {
    update(|store| {
        store.enabled = enabled;
        Ok(())
    })
}

/// The advertised origin survives reopening the desktop pairing sheet.
pub fn address() -> Result<String> {
    let store = load()?;
    Ok(store.address.unwrap_or_else(|| {
        format!(
            "http://{}",
            std::net::SocketAddr::new(
                store.listen.unwrap_or(std::net::Ipv4Addr::LOCALHOST.into()),
                port()
            )
        )
    }))
}

/// Validate everything before saving; changing a listener needs a service restart.
pub fn configure(address: &str, listen: &str) -> Result<bool> {
    let address = validate_address(address)?.to_string();
    let listen: std::net::IpAddr = listen.trim().parse()?;
    color_eyre::eyre::ensure!(private_address(listen), "Choose a private interface");
    let mut restart = false;
    update(|store| {
        restart = !store.enabled
            || store.listen.unwrap_or(std::net::Ipv4Addr::LOCALHOST.into()) != listen;
        store.enabled = true;
        store.listen = Some(listen);
        store.address = Some(address);
        Ok(())
    })?;
    Ok(restart)
}

pub fn pairing_link(address: &str, code: &str) -> Result<String> {
    let address = validate_address(address)?;
    let mut link = url::Url::parse("hex-dictation://pair")?;
    link.query_pairs_mut()
        .append_pair("host", address.as_str())
        .append_pair("code", code);
    Ok(link.to_string())
}

/// Closing or regenerating a desktop invitation invalidates only that invitation.
pub fn cancel_code(code: &str) -> Result<()> {
    let hash = sha256(&normalize_code(code));
    update(|store| {
        store.pairing_codes.retain(|c| c.code_hash != hash);
        Ok(())
    })
}

pub fn code_pending(code: &str) -> Result<bool> {
    let hash = sha256(&normalize_code(code));
    Ok(load()?
        .pairing_codes
        .iter()
        .any(|c| c.code_hash == hash && c.expires_at_ms > now_ms()))
}

/// A new one-time code, valid for `PAIRING_CODE_LIFETIME_MS`.
pub fn issue_pairing_code() -> Result<String> {
    let code = random_code()?;
    let expires_at_ms = now_ms() + PAIRING_CODE_LIFETIME_MS;
    let code_hash = sha256(&normalize_code(&code));
    update(|store| {
        store.pairing_codes.push(PairingCode {
            code_hash: code_hash.clone(),
            expires_at_ms,
        });
        Ok(())
    })?;
    Ok(code)
}

/// Spends `code` once and returns the new device's token, or `None` for an
/// unknown or expired code.
pub fn redeem_pairing_code(
    code: &str,
    label: &str,
    platform: Option<&str>,
) -> Result<Option<Pairing>> {
    let code_hash = sha256(&normalize_code(code));
    let token = random_token()?;
    let device = Device {
        id: random_hex(8)?,
        label: label.trim().chars().take(64).collect(),
        token_hash: sha256(&token),
        paired_at_ms: now_ms(),
        platform: platform
            .filter(|p| matches!(*p, "android" | "ios" | "windows" | "linux" | "macos"))
            .map(str::to_owned),
        last_used_at_ms: None,
    };
    let mut redeemed = false;
    update(|store| {
        let before = store.pairing_codes.len();
        store
            .pairing_codes
            .retain(|pending| pending.code_hash != code_hash);
        redeemed = store.pairing_codes.len() < before;
        if redeemed {
            store.devices.push(device.clone());
        }
        Ok(())
    })?;
    Ok(redeemed.then_some(Pairing { device, token }))
}

/// The paired device a bearer token belongs to.
pub fn device_for_token(token: &str) -> Option<Device> {
    let token_hash = sha256(token);
    load()
        .ok()?
        .devices
        .into_iter()
        .find(|device| device.token_hash == token_hash)
}

/// Called only after a successful transcription response has been sent and closed.
/// Updating by ID under the store lock cannot resurrect a concurrently revoked device.
pub fn record_usage(id: &str, at_ms: u64) -> Result<()> {
    update(|store| {
        if let Some(device) = store.devices.iter_mut().find(|device| device.id == id) {
            device.last_used_at_ms = Some(device.last_used_at_ms.unwrap_or(0).max(at_ms));
        }
        Ok(())
    })
}

pub fn devices() -> Result<Vec<Device>> {
    Ok(load()?.devices)
}

/// Whether a device with `id` was paired and is now revoked.
pub fn revoke(id: &str) -> Result<bool> {
    let mut removed = false;
    update(|store| {
        let before = store.devices.len();
        store.devices.retain(|device| device.id != id);
        removed = store.devices.len() < before;
        Ok(())
    })?;
    Ok(removed)
}

fn path() -> Result<PathBuf> {
    Ok(crate::app_paths::support_dir()?.join("remote.json"))
}

fn load() -> Result<Store> {
    let path = path()?;
    match fs::read(&path) {
        Ok(bytes) => serde_json::from_slice(&bytes).wrap_err("remote.json is not valid"),
        Err(error) if error.kind() == std::io::ErrorKind::NotFound => Ok(Store::default()),
        Err(error) => Err(error).wrap_err("could not read remote.json"),
    }
}

/// Read, change and write `remote.json` under a lock across Hex's threads and processes
/// (the app's request threads and `hex remote …`), so a revoke or a redeemed code is never
/// written over by a change that read the file before it.
fn update(change: impl FnOnce(&mut Store) -> Result<()>) -> Result<()> {
    use fs2::FileExt as _;
    static IN_PROCESS: std::sync::Mutex<()> = std::sync::Mutex::new(());
    let _thread = IN_PROCESS.lock().unwrap_or_else(|error| error.into_inner());
    let path = path()?;
    if let Some(parent) = path.parent() {
        fs::create_dir_all(parent)?;
    }
    let lock = fs::OpenOptions::new()
        .create(true)
        .truncate(false)
        .write(true)
        .open(path.with_extension("json.lock"))?;
    lock.lock_exclusive()
        .wrap_err("could not lock remote.json")?;
    let mut store = load()?;
    if store.machine_id.is_empty() {
        store.machine_id = random_hex(16)?;
    }
    let now = now_ms();
    store.pairing_codes.retain(|code| code.expires_at_ms > now);
    change(&mut store)?;
    write_private(&path, &serde_json::to_vec_pretty(&store)?)
}

pub(crate) fn write_private(path: &std::path::Path, bytes: &[u8]) -> Result<()> {
    if let Some(parent) = path.parent() {
        fs::create_dir_all(parent)?;
    }
    // Its own temporary file per write, so two writers never share one.
    static WRITES: std::sync::atomic::AtomicU64 = std::sync::atomic::AtomicU64::new(0);
    let write = WRITES.fetch_add(1, std::sync::atomic::Ordering::Relaxed);
    let temporary = path.with_extension(format!("json.{}-{write}.tmp", std::process::id()));
    {
        use std::io::Write as _;
        let mut options = fs::OpenOptions::new();
        options.write(true).create(true).truncate(true);
        #[cfg(unix)]
        {
            use std::os::unix::fs::OpenOptionsExt;
            options.mode(0o600);
        }
        let mut file = options.open(&temporary)?;
        file.write_all(bytes)?;
        file.sync_all()?;
    }
    fs::rename(&temporary, path).wrap_err("could not save remote.json")
}

/// `ABCD-EFGH-JKLM` and `abcdefghjklm` are the same code.
fn normalize_code(code: &str) -> String {
    code.chars()
        .filter(char::is_ascii_alphanumeric)
        .map(|character| character.to_ascii_uppercase())
        .collect()
}

fn random_code() -> Result<String> {
    let mut code = String::with_capacity(CODE_LENGTH);
    while code.len() < CODE_LENGTH {
        let mut byte = [0_u8; 1];
        getrandom::fill(&mut byte).map_err(|error| eyre!("no randomness: {error}"))?;
        // 32 symbols divide 256 evenly, so taking the low five bits is unbiased.
        code.push(CODE_ALPHABET[usize::from(byte[0]) % CODE_ALPHABET.len()] as char);
    }
    Ok(code)
}

fn random_token() -> Result<String> {
    Ok(format!("hexr_{}", random_hex(32)?))
}

fn random_hex(bytes: usize) -> Result<String> {
    let mut random = vec![0_u8; bytes];
    getrandom::fill(&mut random).map_err(|error| eyre!("no randomness: {error}"))?;
    Ok(to_hex(&random))
}

fn sha256(value: &str) -> String {
    to_hex(&Sha256::digest(value.as_bytes()))
}

fn to_hex(bytes: &[u8]) -> String {
    bytes.iter().map(|byte| format!("{byte:02x}")).collect()
}

/// The name people gave this machine: the macOS computer name, else the host name.
fn hostname() -> Option<String> {
    let command = if cfg!(target_os = "macos") {
        ("scutil", &["--get", "ComputerName"][..])
    } else {
        ("hostname", &[][..])
    };
    let output = crate::desktop::background_process::command(command.0)
        .args(command.1)
        .output()
        .ok()?;
    let name = String::from_utf8(output.stdout).ok()?.trim().to_owned();
    (!name.is_empty()).then_some(name)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn the_listener_accepts_only_specific_private_interfaces() {
        for ip in [
            "127.0.0.1",
            "10.0.2.2",
            "192.168.1.20",
            "172.16.1.20",
            "100.64.1.2",
            "::1",
            "fd7a:115c:a1e0::1",
        ] {
            assert!(private_address(ip.parse().unwrap()), "{ip}");
        }
        for ip in [
            "0.0.0.0",
            "8.8.8.8",
            "100.128.0.1",
            "169.254.169.254",
            "::",
            "2001:4860:4860::8888",
        ] {
            assert!(!private_address(ip.parse().unwrap()), "{ip}");
        }
    }

    #[test]
    fn a_pairing_address_is_an_origin_without_embedded_secrets() {
        assert_eq!(
            validate_address("test.example:47831").unwrap().scheme(),
            "https"
        );
        assert_eq!(
            validate_address("http://192.168.1.20:47831")
                .unwrap()
                .scheme(),
            "http"
        );
        for address in [
            "file:///tmp/hex",
            "https://user:secret@example.com",
            "https://example.com/path",
            "https://example.com/?token=secret",
        ] {
            assert!(validate_address(address).is_err(), "{address}");
        }
    }

    fn with_support_dir(test: impl FnOnce()) {
        let directory = std::env::temp_dir().join(format!("hex-remote-{}", random_hex(6).unwrap()));
        // SAFETY: tests that touch the environment run this crate's tests in their own process.
        unsafe { std::env::set_var("HEX_APPLICATION_SUPPORT_DIR", &directory) };
        test();
        let _ = fs::remove_dir_all(directory);
    }

    #[test]
    fn legacy_remote_device_records_load_without_type_or_usage() {
        let device: Device = serde_json::from_str(
            r#"{"id":"legacy","label":"Old phone","tokenHash":"test","pairedAtMs":1}"#,
        )
        .unwrap();
        assert_eq!(device.platform, None);
        assert_eq!(device.last_used_at_ms, None);
    }

    #[test]
    fn a_pairing_code_works_once_and_its_device_can_be_revoked() {
        with_support_dir(|| {
            assert!(configure("http://192.168.1.20:47831", "0.0.0.0").is_err());
            assert!(!enabled());
            assert!(configure("http://192.168.1.20:47831", "192.168.1.20").unwrap());
            assert!(!configure("http://192.168.1.20:47831", "192.168.1.20").unwrap());
            assert_eq!(address().unwrap(), "http://192.168.1.20:47831/");
            let discarded = issue_pairing_code().unwrap();
            assert!(code_pending(&discarded).unwrap());
            cancel_code(&discarded).unwrap();
            assert!(!code_pending(&discarded).unwrap());
            assert!(
                redeem_pairing_code(
                    &discarded,
                    "Android-emulated-20261201T120000Z",
                    Some("android")
                )
                .unwrap()
                .is_none()
            );
            let code = issue_pairing_code().unwrap();
            assert_eq!(code.len(), CODE_LENGTH);

            let spaced = format!("{}-{}", &code[..6], code[6..].to_lowercase());
            let pairing = redeem_pairing_code(&spaced, "Test phone", Some("ios"))
                .unwrap()
                .unwrap();
            assert!(redeem_pairing_code(&code, "again", None).unwrap().is_none());

            let device = device_for_token(&pairing.token).unwrap();
            assert_eq!(device.label, "Test phone");
            assert_eq!(device.platform.as_deref(), Some("ios"));
            assert_eq!(device.last_used_at_ms, None);
            record_usage(&device.id, 200).unwrap();
            record_usage(&device.id, 100).unwrap();
            assert_eq!(
                device_for_token(&pairing.token).unwrap().last_used_at_ms,
                Some(200)
            );
            assert!(device_for_token("hexr_wrong").is_none());

            assert!(revoke(&device.id).unwrap());
            record_usage(&device.id, 300).unwrap();
            assert!(device_for_token(&pairing.token).is_none());
            assert!(devices().unwrap().is_empty());
        });
    }
}

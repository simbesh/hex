//! Paired-device text delivery. Clipboard bytes never enter logs or history.
use std::net::TcpStream;
use std::sync::Mutex;
use std::time::Duration;

use super::super::{
    HttpContext, HttpRequest, HttpResponse, RequestAction, read_body_bounded, write_response,
};
use super::Action;

const MAX_BYTES: usize = 40_000;
// Serialize replacement and notification, and reject overload rather than queue old clipboards.
static DELIVERY: Mutex<()> = Mutex::new(());

pub(super) fn action(request: HttpRequest) -> RequestAction {
    let paired = super::paired_device(&request).is_some();
    let enabled = crate::labs::remote_clipboard() && supported();
    route(request, paired, enabled)
}

fn route(request: HttpRequest, paired: bool, enabled: bool) -> RequestAction {
    if !paired {
        return RequestAction::Respond(HttpResponse::code(401, "not-paired"));
    }
    if !enabled {
        return RequestAction::Respond(HttpResponse::code(403, "clipboard-disabled"));
    }
    if !request.has_content_type("text/plain") {
        return RequestAction::Respond(HttpResponse::code(415, "unsupported-text"));
    }
    let Some(content_length) = request.content_length else {
        return RequestAction::Respond(HttpResponse::code(411, "length-required"));
    };
    if content_length == 0 || content_length > MAX_BYTES {
        return RequestAction::Respond(HttpResponse::code(413, "invalid-size"));
    }
    RequestAction::Remote(Action::Clipboard {
        content_length,
        body_prefix: request.body_prefix,
    })
}

pub(super) fn supported() -> bool {
    cfg!(target_os = "linux") && std::env::var_os("WAYLAND_DISPLAY").is_some()
}

pub(super) fn receive(
    stream: &mut TcpStream,
    length: usize,
    mut body: Vec<u8>,
    context: &HttpContext,
) {
    let response = if read_body_bounded(
        stream,
        length,
        &mut body,
        &context.shutdown,
        MAX_BYTES,
        Duration::from_secs(3),
    )
    .is_err()
    {
        HttpResponse::code(400, "invalid-request")
    } else if let Some(text) = valid_text(&body) {
        if !crate::labs::remote_clipboard() || !supported() {
            HttpResponse::code(403, "clipboard-disabled")
        } else if let Ok(_delivery) = DELIVERY.try_lock() {
            deliver(text, &context.shutdown)
        } else {
            HttpResponse::code(429, "clipboard-busy")
        }
    } else {
        HttpResponse::code(400, "invalid-text")
    };
    let _ = write_response(stream, response);
}

fn valid_text(bytes: &[u8]) -> Option<&str> {
    if bytes.len() > MAX_BYTES {
        return None;
    }
    std::str::from_utf8(bytes)
        .ok()
        .filter(|text| !text.trim().is_empty() && !text.contains('\0'))
}

#[cfg(target_os = "linux")]
fn deliver(text: &str, stop: &std::sync::atomic::AtomicBool) -> HttpResponse {
    use crate::desktop::background_process::command;
    use crate::linux::paste::run_helper;
    let mut copy = command("wl-copy");
    copy.args(["--type", "text/plain;charset=utf-8"]);

    finish_delivery(
        || run_helper(copy, text.as_bytes(), stop, Duration::from_secs(3)).is_ok(),
        notify,
    )
}

/// Use the desktop notification service directly; no libnotify helper or payload preview.
#[cfg(target_os = "linux")]
fn notify() -> bool {
    use crate::desktop::i18n::tr;
    let Ok(runtime) = tokio::runtime::Builder::new_current_thread()
        .enable_all()
        .build()
    else {
        return false;
    };
    runtime.block_on(async {
        let send = async {
            let connection = zbus::Connection::session().await?;
            let hints = std::collections::HashMap::<&str, zbus::Variant<'_>>::new();
            let reply = connection
                .call_method(
                    Some("org.freedesktop.Notifications"),
                    "/org/freedesktop/Notifications",
                    Some("org.freedesktop.Notifications"),
                    "Notify",
                    &(
                        "Hex",
                        0_u32,
                        "edit-paste",
                        tr("Clipboard received"),
                        tr("Copied text from your paired device is ready to paste"),
                        Vec::<&str>::new(),
                        hints,
                        -1_i32,
                    ),
                )
                .await?;
            reply.body().deserialize::<u32>()
        };
        matches!(
            tokio::time::timeout(Duration::from_secs(2), send).await,
            Ok(Ok(_))
        )
    })
}

#[cfg(any(target_os = "linux", test))]
fn finish_delivery(copy: impl FnOnce() -> bool, notify: impl FnOnce() -> bool) -> HttpResponse {
    if !copy() {
        return HttpResponse::code(503, "clipboard-unavailable");
    }
    let notified = notify();
    if !notified {
        tracing::warn!("remote clipboard copied but desktop notification unavailable");
    }
    HttpResponse::json(
        200,
        &serde_json::json!({"copied": true, "notified": notified}),
    )
}

#[cfg(not(target_os = "linux"))]
fn deliver(_text: &str, _stop: &std::sync::atomic::AtomicBool) -> HttpResponse {
    HttpResponse::code(503, "clipboard-unavailable")
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn clipboard_preserves_unicode_and_formatting_but_rejects_invalid_payloads() {
        let text = "  Hello 👋\n世界\t ";
        assert_eq!(valid_text(text.as_bytes()), Some(text));
        for bytes in [
            vec![],
            b" \n\t".to_vec(),
            vec![0xff],
            b"a\0b".to_vec(),
            vec![b'a'; MAX_BYTES + 1],
        ] {
            assert_eq!(valid_text(&bytes), None);
        }
        assert!(valid_text(&vec![b'a'; MAX_BYTES]).is_some());
    }
    fn request() -> HttpRequest {
        HttpRequest {
            method: "POST".into(),
            path: "/remote/clipboard".into(),
            host: None,
            authorization: None,
            dictation_token: None,
            stream_token: None,
            remote_application: None,
            content_type: Some("text/plain; charset=utf-8".into()),
            content_length: Some(5),
            body_prefix: b"hello".to_vec(),
        }
    }
    fn status(action: RequestAction) -> u16 {
        let RequestAction::Respond(response) = action else {
            panic!("expected rejection")
        };
        response.status
    }
    #[test]
    fn clipboard_requires_pairing_opt_in_text_type_and_a_bounded_length() {
        assert_eq!(status(route(request(), false, true)), 401);
        assert_eq!(status(route(request(), true, false)), 403);
        let mut r = request();
        r.content_type = Some("application/json".into());
        assert_eq!(status(route(r, true, true)), 415);
        let mut r = request();
        r.content_length = None;
        assert_eq!(status(route(r, true, true)), 411);
        for length in [0, MAX_BYTES + 1] {
            let mut r = request();
            r.content_length = Some(length);
            assert_eq!(status(route(r, true, true)), 413);
        }
        assert!(matches!(
            route(request(), true, true),
            RequestAction::Remote(Action::Clipboard { .. })
        ));
    }
    #[test]
    fn clipboard_notifies_only_after_successful_copy_and_reports_notification_failure_separately() {
        assert_eq!(
            finish_delivery(|| false, || panic!("must not notify a failed copy")).status,
            503
        );
        for notified in [true, false] {
            let copied = std::cell::Cell::new(false);
            let response = finish_delivery(
                || {
                    copied.set(true);
                    true
                },
                || {
                    assert!(copied.get());
                    notified
                },
            );
            assert_eq!(response.status, 200);
            let body: serde_json::Value = serde_json::from_slice(&response.body).unwrap();
            assert_eq!(
                body,
                serde_json::json!({"copied": true, "notified": notified})
            );
        }
    }
    #[test]
    fn clipboard_rejects_unpaired_before_reading_body() {
        let request = HttpRequest {
            method: "POST".into(),
            path: "/remote/clipboard".into(),
            host: None,
            authorization: None,
            dictation_token: None,
            stream_token: None,
            remote_application: None,
            content_type: Some("text/plain".into()),
            content_length: Some(5),
            body_prefix: b"hello".to_vec(),
        };
        let RequestAction::Respond(response) = action(request) else {
            panic!("must reject unauthenticated request")
        };
        assert_eq!(response.status, 401);
    }
}

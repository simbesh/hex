//! Paired devices share the same private store and protocol as `hex remote`.
use super::controls::{self, ButtonKind, METRICS, ModalWidth, Paint, button};
use super::{Modal, Ui};
use crate::desktop::i18n::tr;
use crate::remote::pairing;
use rune::{El, Pixels, TextEdit, col, row, text};
use rune_kit::TextInput;

#[derive(Default)]
pub(super) struct State {
    address: TextEdit,
    listen: TextEdit,
    invitation: Option<Invitation>,
    devices: Vec<(String, String, u64)>,
    remove: Option<String>,
    error: Option<&'static str>,
    restart: bool,
    next_poll: f64,
}
const QR_SIZE: f32 = 200.0;

struct Invitation {
    code: String,
    address: String,
    pixels: Pixels,
}

pub(super) fn open(ui: &mut Ui) {
    if !ui.settings.labs.remote_devices {
        return;
    }
    ui.open_modal(Modal::RemoteDevices);
    ui.remote_devices = State::default();
    if ui.live() {
        match (
            pairing::address(),
            pairing::listen_address(),
            pairing::devices(),
        ) {
            (Ok(address), Ok(listen), Ok(devices)) => {
                ui.remote_devices.address.text = address;
                ui.remote_devices.listen.text = listen.to_string();
                ui.remote_devices.devices = devices
                    .into_iter()
                    .map(|d| (d.id, d.label, d.paired_at_ms))
                    .collect();
            }
            _ => ui.remote_devices.error = Some("Could not read paired devices"),
        }
    }
}
fn close(ui: &mut Ui) {
    ui.close_modal_if(Modal::RemoteDevices);
}
pub(super) fn on_close(ui: &mut Ui) {
    if let Some(invite) = ui.remote_devices.invitation.take()
        && ui.live()
    {
        let _ = pairing::cancel_code(&invite.code);
    }
}
fn invite(address: String, code: String) -> color_eyre::Result<Invitation> {
    let qr = qrcode::QrCode::new(pairing::pairing_link(&address, &code)?)?;
    // QR contrast and its four-module quiet zone are protocol requirements, independent of theme.
    let side = qr.width() + 8;
    let scale = 4;
    let width = side * scale;
    let mut rgba = vec![255; width * width * 4];
    for y in 0..qr.width() {
        for x in 0..qr.width() {
            if qr[(x, y)] == qrcode::Color::Dark {
                for dy in 0..scale {
                    for dx in 0..scale {
                        let i = (((y + 4) * scale + dy) * width + (x + 4) * scale + dx) * 4;
                        rgba[i..i + 3].fill(0);
                    }
                }
            }
        }
    }
    let pixels = Pixels::default();
    pixels.set(width as u32, width as u32, rgba);
    Ok(Invitation {
        code,
        address,
        pixels,
    })
}
fn generate(ui: &mut Ui) {
    if !ui.settings.labs.remote_devices {
        return;
    }
    on_close(ui);
    let s = &mut ui.remote_devices;
    s.error = None;
    let result = if ui.is_fixture() {
        invite(
            ui.remote_devices.address.text.clone(),
            "23456789ABCD".into(),
        )
    } else {
        (|| {
            let s = &mut ui.remote_devices;
            s.restart |= pairing::configure(&s.address.text, &s.listen.text)?;
            let code = pairing::issue_pairing_code()?;
            match invite(pairing::address()?, code.clone()) {
                Ok(invite) => Ok(invite),
                Err(error) => {
                    let _ = pairing::cancel_code(&code);
                    Err(error)
                }
            }
        })()
    };
    match result {
        Ok(invite) => ui.remote_devices.invitation = Some(invite),
        Err(_) => {
            ui.remote_devices.error = Some("Check the server address and private listening IP")
        }
    }
}
fn remove(ui: &mut Ui, id: &str) {
    let result = if ui.live() {
        pairing::revoke(id).map(|_| ())
    } else {
        Ok(())
    };
    match result {
        Ok(()) => {
            ui.remote_devices.devices.retain(|(key, _, _)| key != id);
            ui.remote_devices.remove = None;
        }
        Err(_) => ui.remote_devices.error = Some("Could not remove device"),
    }
}
pub(super) fn poll(ui: &mut Ui, clock: f64) -> bool {
    if ui.modal != Some(Modal::RemoteDevices) {
        return false;
    }
    if !ui.settings.labs.remote_devices {
        close(ui);
        return true;
    }
    if !ui.live() || clock < ui.remote_devices.next_poll {
        return false;
    }
    ui.remote_devices.next_poll = clock + 1.0;
    let mut changed = false;
    if let Ok(devices) = pairing::devices() {
        let devices: Vec<_> = devices
            .into_iter()
            .map(|d| (d.id, d.label, d.paired_at_ms))
            .collect();
        changed |= devices != ui.remote_devices.devices;
        ui.remote_devices.devices = devices;
    }
    if let Some(invite) = &ui.remote_devices.invitation {
        match pairing::code_pending(&invite.code) {
            Ok(false) => {
                ui.remote_devices.invitation = None;
                changed = true;
            }
            Err(_) => {
                ui.remote_devices.error = Some("Could not read paired devices");
                changed = true;
            }
            _ => {}
        }
    }
    changed
}
fn label(p: Paint, key: &str, value: &str) -> El {
    text(value).key(key).font(p.k.ty.ui).color(p.text()).wrap()
}
pub(super) fn modal(ui: &Ui, p: Paint) -> [El; 2] {
    let s = &ui.remote_devices;
    let address = TextInput::new(&s.address)
        .placeholder("https://computer.example")
        .on_edit(|ui: &mut Ui| &mut ui.remote_devices.address)
        .build(p.k)
        .key("remote-address")
        .label(tr("Server address"));
    let listen = TextInput::new(&s.listen)
        .placeholder("127.0.0.1")
        .on_edit(|ui: &mut Ui| &mut ui.remote_devices.listen)
        .build(p.k)
        .key("remote-listen")
        .label(tr("Listening IP"));
    let mut items = vec![
        label(p, "address-label", tr("Server address")),
        address,
        label(p, "listen-label", tr("Listening IP")),
        listen,
        controls::note(
            "remote-network-note",
            tr("Use an existing LAN, VPN or HTTPS proxy. HTTP requires a trusted private network."),
            p.muted(),
        ),
    ];
    if let Some(invite) = &s.invitation {
        let code = format!("{}-{}", &invite.code[..6], &invite.code[6..]);
        items.push(
            row()
                .key("invitation")
                .gap(METRICS.detail_pad)
                .center_y()
                .child(
                    col()
                        .key("pairing-qr")
                        .size(QR_SIZE, QR_SIZE)
                        .pixels(&invite.pixels)
                        .role("img")
                        .label(tr("Pairing QR code")),
                )
                .child(
                    col()
                        .key("pairing-details")
                        .gap(8.0)
                        .shrink()
                        .child(label(p, "invite-address", &invite.address))
                        .child(label(p, "pairing-code", &code))
                        .child(controls::note(
                            "expiry",
                            tr("One use, valid for five minutes"),
                            p.muted(),
                        )),
                ),
        );
    }
    if s.restart {
        items.push(controls::note(
            "remote-restart-needed",
            tr("Restart Hex to apply the listener settings"),
            p.muted(),
        ));
    }
    if let Some(error) = s.error {
        items.push(controls::note("remote-error", tr(error), p.danger()));
    }
    items.push(label(p, "devices-title", tr("Paired devices")));
    if s.devices.is_empty() {
        items.push(controls::note(
            "remote-empty",
            tr("No paired devices"),
            p.muted(),
        ));
    }
    for (id, name, paired_at) in &s.devices {
        let selected = s.remove.as_ref() == Some(id);
        let target = id.clone();
        let mut device = row().key(format!("device-{id}")).gap(8.0).center_y().child(
            col()
                .key("device-detail")
                .gap(4.0)
                .grow(1.0)
                .child(label(p, "device-name", name))
                .child(
                    text(if ui.is_fixture() {
                        "2024-03-09 12:00".to_owned()
                    } else {
                        crate::meeting::query::iso_local(*paired_at)
                            .chars()
                            .take(16)
                            .collect::<String>()
                            .replace('T', " ")
                    })
                    .key("device-paired-at")
                    .font(p.meta())
                    .color(p.muted()),
                ),
        );
        if selected {
            device = device.child(button(
                p,
                "cancel-remove",
                tr("Cancel"),
                ButtonKind::Secondary,
                |ui, _| ui.remote_devices.remove = None,
            ));
        }
        device = device.child(button(
            p,
            &format!("remove-{id}"),
            tr(if selected {
                "Remove device"
            } else {
                "Remove…"
            }),
            if selected {
                ButtonKind::Danger
            } else {
                ButtonKind::Secondary
            },
            move |ui, _| {
                if selected {
                    remove(ui, &target);
                } else {
                    ui.remote_devices.remove = Some(target.clone());
                }
            },
        ));
        items.push(device);
    }
    let panel = controls::modal_panel(
        p,
        "remote-devices",
        tr("Remote devices"),
        ModalWidth::Medium,
        vec![controls::modal_scroll_body(p, "remote-body", items)],
        vec![
            button(
                p,
                "remote-restart",
                tr("Restart Hex"),
                ButtonKind::Secondary,
                |ui, _| {
                    ui.ask(super::platform::PlatformRequest::Permission(
                        crate::desktop::onboarding::PermissionAction::Restart,
                    ));
                },
            ),
            button(
                p,
                "remote-generate",
                tr("Pair device"),
                ButtonKind::Primary,
                |ui, _| generate(ui),
            ),
            button(
                p,
                "remote-done",
                tr("Done"),
                ButtonKind::Secondary,
                |ui, _| close(ui),
            ),
        ],
    );
    controls::modal_sheet(p, "remote-devices", panel, close)
}

pub(super) fn fixture(ui: &mut Ui, paired: bool) {
    ui.settings.labs.remote_devices = true;
    open(ui);
    ui.remote_devices.address.text = "http://192.168.1.20:47831".into();
    ui.remote_devices.listen.text = "192.168.1.20".into();
    if paired {
        ui.remote_devices.devices.push((
            "fixture-phone".into(),
            "Android phone".into(),
            1_710_000_000_000,
        ));
    }
    generate(ui);
}

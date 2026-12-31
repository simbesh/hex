use super::*;

#[test]
fn remote_devices_are_accessible_from_labs_and_gated() {
    let mut rt = runtime("portal", true, (980.0, 1400.0));
    rt.state.labs_open = true;
    rt.state.lab_store.search.text = "Remote devices".into();
    rt.invalidate();
    settle(&mut rt);
    assert!(rt.find("lab-remote-devices").is_some());
    assert!(rt.find("remote-manage").is_none());
    rt.state.settings.labs.remote_devices = true;
    rt.invalidate();
    settle(&mut rt);
    tap(&mut rt, "remote-manage");
    assert_eq!(rt.state.modal, Some(Modal::RemoteDevices));
    rt.state.settings.labs.remote_devices = false;
    rt.invalidate();
    settle(&mut rt);
    assert_eq!(rt.state.modal, None);
}

#[test]
fn remote_devices_removal_requires_confirmation_and_can_be_cancelled() {
    let mut rt = runtime("remote-devices-paired", true, (980.0, 1000.0));
    tap(&mut rt, "remove-fixture-phone");
    assert!(
        texts(&rt)
            .iter()
            .any(|t| t == "Android-emulated-20240309T120000Z")
    );
    tap(&mut rt, "cancel-remove");
    assert!(rt.find("remove-fixture-phone").is_some());
    tap(&mut rt, "remove-fixture-phone");
    tap(&mut rt, "remove-fixture-phone");
    assert!(texts(&rt).iter().any(|t| t == "No paired devices"));
    assert!(rt.find("remove-fixture-phone").is_none());
}

#[test]
fn remote_pairing_has_accessible_fields_qr_and_fork_identity() {
    let rt = runtime("remote-devices", true, (980.0, 1000.0));
    for key in [
        "remote-address",
        "remote-listen",
        "pairing-qr",
        "pairing-code",
        "fork-label",
    ] {
        assert!(rt.find(key).is_some(), "{key}");
    }
    assert!(texts(&rt).iter().any(|t| t == "234567-89ABCD"));
}

#[test]
fn remote_pairing_at_minimum_size_goldens() {
    let _goldens = Goldens::collect();
    for dark in [true, false] {
        check_render(
            "remote-devices-minimum",
            dark,
            render("remote-devices-paired", dark, MIN_WINDOW_SIZE),
        );
    }
}

#[test]
fn remote_devices_goldens() {
    let _goldens = Goldens::collect();
    for scene in ["remote-devices", "remote-devices-paired"] {
        for dark in [true, false] {
            check_golden(scene, dark, (980.0, 1000.0));
        }
    }
}

#[test]
fn remote_devices_show_platform_and_last_use_separately_from_name() {
    let rt = runtime("remote-devices-paired", true, (980.0, 1000.0));
    let labels = texts(&rt);
    for expected in [
        "Android-emulated-20240309T120000Z",
        "Android",
        "Paired: 2024-03-09 12:00",
        "Last used: 2024-03-10 14:30",
    ] {
        assert!(labels.iter().any(|text| text == expected), "{expected}");
    }
}

#[test]
fn remote_clipboard_is_opt_in_and_has_light_and_dark_goldens() {
    let _goldens = Goldens::collect();
    for dark in [true, false] {
        let rt = runtime("remote-clipboard", dark, (980.0, 1000.0));
        assert!(!rt.state.settings.labs.remote_clipboard);
        assert!(rt.find("lab-remote-clipboard").is_some());
        check_golden("remote-clipboard", dark, (980.0, 1000.0));
    }
}

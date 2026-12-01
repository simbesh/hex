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
    assert!(texts(&rt).iter().any(|t| t == "Android phone"));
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
fn remote_devices_goldens() {
    let _goldens = Goldens::collect();
    for scene in ["remote-devices", "remote-devices-paired"] {
        for dark in [true, false] {
            check_golden(scene, dark, (980.0, 1000.0));
        }
    }
}

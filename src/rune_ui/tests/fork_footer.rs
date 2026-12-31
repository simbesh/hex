use super::*;

#[test]
fn the_local_version_starts_a_check_and_reports_acceptance_not_completion() {
    let mut rt = runtime("linux-local-update", true, MIN_WINDOW_SIZE);
    let link = accessibility_tests::node(&rt, "fork-label");
    assert_eq!(link["role"], "link");
    assert_eq!(link["name"], "simbesh/hex");
    let version = accessibility_tests::node(&rt, "version");
    assert_eq!(version["role"], "button");
    assert_eq!(version["name"], "Check for updates");
    assert!(texts(&rt).iter().any(|text| text == "Check for updates"));
    tap(&mut rt, "version");
    assert!(matches!(
        sent(&rt),
        [Request::Desktop(DesktopAction::CheckForUpdates)]
    ));
    assert!(
        texts(&rt)
            .iter()
            .any(|text| text == "Checking for updates…")
    );
    tap(&mut rt, "version");
    assert_eq!(
        sent(&rt).len(),
        1,
        "ignore repeats while a check is pending"
    );
    rt.state.view.as_mut().unwrap().update_status = DesktopUpdateStatus::Current;
    rt.invalidate();
    settle(&mut rt);
    assert!(texts(&rt).iter().any(|text| text == "Update check started"));
    assert!(!texts(&rt).iter().any(|text| text == "Hex is up to date"));
    rt.state.view.as_mut().unwrap().update_status = DesktopUpdateStatus::Failed;
    rt.invalidate();
    settle(&mut rt);
    assert!(
        texts(&rt)
            .iter()
            .any(|text| text == "Couldn't check for updates")
    );
    tap(&mut rt, "version");
    assert_eq!(
        sent(&rt).len(),
        2,
        "the version remains available for retry"
    );
}

#[test]
fn source_builds_without_the_local_updater_keep_a_noninteractive_version() {
    let mut rt = runtime("mac-local-build", true, PANE_SIZE);
    assert_eq!(accessibility_tests::node(&rt, "version")["role"], "group");
    tap(&mut rt, "version");
    assert!(sent(&rt).is_empty());
}

#[test]
fn local_update_goldens() {
    let _goldens = Goldens::collect();
    for dark in [true, false] {
        check_golden("linux-local-update", dark, PANE_SIZE);
        check_golden("linux-local-update-started", dark, PANE_SIZE);
    }
}

//! Fork attribution stays independent of the version and update controls.
use super::*;

pub(super) fn credit(p: Paint) -> El {
    let line = |key: &str, words: &str| {
        sidebar_update::styled_line(p, key, words, p.k.ty.small, p.faint()).px(0.0)
    };
    row()
        .key("fork-credit")
        .px(sidebar_v2::footer_pad(p))
        .gap(4.0)
        .center_y()
        .child(line("fork-prefix", "fork:"))
        .child(
            line("fork-label", "simbesh/hex")
                .role("link")
                .label("simbesh/hex")
                .focusable(true)
                .hover(p.k.c.hover)
                .press(p.k.c.pressed)
                .on_press(|ui: &mut Ui| {
                    if ui.live() {
                        let _ = crate::desktop::opencode_catalog::open_url(
                            "https://github.com/simbesh/hex",
                        );
                    }
                }),
        )
}

pub(super) fn updates_enabled(build: BuildKind, status: Option<&DesktopUpdateStatus>) -> bool {
    // A local host advertises these states only when its fork updater is
    // installed. Other source builds retain their non-interactive badge.
    matches!(build, BuildKind::Local { .. })
        && matches!(
            status,
            Some(
                DesktopUpdateStatus::Current
                    | DesktopUpdateStatus::Checking
                    | DesktopUpdateStatus::Failed
            )
        )
}

pub(super) fn update_status(p: Paint, asked: bool) -> El {
    let (label, color) = if asked {
        (tr("Update check started"), p.k.c.text_muted)
    } else {
        (tr("Check for updates"), p.faint())
    };
    sidebar_update::styled_line(p, "update-status", label, p.k.ty.small, color)
}

pub(super) fn local_version(p: Paint, version: El, words: String, enabled: bool) -> El {
    if !enabled {
        return version
            .role("group")
            .label(words)
            .help(tr("Local build · updates off"))
            .help_above();
    }
    let label = tr("Check for updates");
    version
        .role("button")
        .label(label)
        .help(label)
        .help_above()
        .focusable(true)
        .focus_ring(2.0, -2.0, p.k.c.border_focus)
        .hover(p.k.c.hover)
        .press(p.k.c.pressed)
        .on_press(|ui: &mut Ui| {
            if let Some(view) = &mut ui.view {
                if view.update_status == DesktopUpdateStatus::Checking {
                    return;
                }
                view.update_status = DesktopUpdateStatus::Checking;
            }
            ui.update_asked = true;
            ui.send(Request::Desktop(DesktopAction::CheckForUpdates));
        })
}

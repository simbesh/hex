//! Fork attribution stays independent of the version and update controls.
use super::*;

pub(super) fn credit(p: Paint) -> El {
    let line = |key: &str, words: &str| {
        sidebar_update::styled_line(p, key, words, p.k.ty.small, p.faint())
    };
    row()
        .key("fork-credit")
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

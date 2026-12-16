//! Desktop actions dispatched by the Linux host.

use super::*;

impl LinuxDesktopHost {
    pub(super) fn dispatch(&mut self, action: DesktopAction) -> Result<()> {
        match action {
            DesktopAction::ClearError => {
                self.error = None;
                self.settings_error = None;
                self.dismissed_failure_at = self.activity.last_failure.as_ref().map(|(at, _)| *at);
            }
            DesktopAction::CheckForUpdates if self.fork_updater.is_some() => {
                if let Some(updater) = &mut self.fork_updater {
                    updater.request();
                }
            }
            DesktopAction::CheckForUpdates
            | DesktopAction::OpenUpdate
            | DesktopAction::RestartIntoUpdate
            | DesktopAction::ConfirmUpdateSwitch
            | DesktopAction::WindowFocused => {
                if let Err(error) = self.updater.act(&action) {
                    if action.is_meeting_hold(&error) {
                        return Ok(());
                    }
                    self.error = Some(format!("Could not restart Hex: {error:#}"));
                    return Err(error);
                }
                // Only an accepted restart relaunches with the window open;
                // a refused one leaves the next launch as it was.
                if matches!(action, DesktopAction::RestartIntoUpdate)
                    && let Some(marker) = reopen_marker()
                {
                    let _ = std::fs::write(marker, b"");
                }
            }
            DesktopAction::SetDictationShortcut(shortcut) => {
                self.set_hotkey(ShortcutTarget::Dictation, shortcut)?;
            }
            DesktopAction::StartListening => {
                self.error = None;
                self.dismissed_failure_at = self.activity.last_failure.as_ref().map(|(at, _)| *at);
                self.start();
                self.remember_listening(true);
            }
            DesktopAction::StopListening => {
                if let Some(listener) = &self.listener {
                    listener.hotkey_status.forget_on_stop();
                }
                self.stop();
                self.remember_listening(false);
            }
            DesktopAction::ConfigureShortcuts => {
                if let Some(listener) = &self.listener {
                    listener.hotkey_status.configure();
                }
            }
        }
        Ok(())
    }
}

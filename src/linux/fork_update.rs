//! The optional user-installed fork updater. Starting its oneshot unit is
//! separate from the upstream release updater: it builds and installs dev.

use std::path::PathBuf;
use std::process::{Command, Stdio};
use std::thread::JoinHandle;
use std::time::{Duration, Instant};

use crate::desktop::background_process;
use crate::desktop::host::DesktopUpdateStatus;

const UNIT: &str = "hex-desktop-update.service";

pub(super) struct ForkUpdater {
    worker: Option<JoinHandle<bool>>,
    status: DesktopUpdateStatus,
}

impl ForkUpdater {
    pub(super) fn detect(upstream_status: &DesktopUpdateStatus) -> Option<Self> {
        if cfg!(test)
            || !crate::app_paths::is_local_build()
            || *upstream_status != DesktopUpdateStatus::SourceBuild
        {
            return None;
        }
        let config = std::env::var_os("XDG_CONFIG_HOME")
            .map(PathBuf::from)
            .filter(|path| path.is_absolute())
            .or_else(|| crate::app_paths::home_dir().map(|home| home.join(".config")))?;
        config
            .join("systemd/user")
            .join(UNIT)
            .is_file()
            .then(|| Self {
                worker: None,
                status: DesktopUpdateStatus::Current,
            })
    }

    pub(super) fn request(&mut self) {
        if self.worker.is_some() {
            return;
        }
        self.status = DesktopUpdateStatus::Checking;
        match std::thread::Builder::new()
            .name("fork-update".into())
            .spawn(|| run(start_command(), Duration::from_secs(5)))
        {
            Ok(worker) => self.worker = Some(worker),
            Err(error) => {
                tracing::warn!(%error, "could not start the fork update request");
                self.status = DesktopUpdateStatus::Failed;
            }
        }
    }

    pub(super) fn refresh(&mut self) {
        if let Some(worker) = self.worker.take_if(|worker| worker.is_finished()) {
            // Current means the request was accepted, not that a background
            // build finished. The local-build footer says "Update check started".
            self.status = if worker.join().unwrap_or(false) {
                DesktopUpdateStatus::Current
            } else {
                DesktopUpdateStatus::Failed
            };
        }
    }

    pub(super) fn status(&self) -> DesktopUpdateStatus {
        self.status.clone()
    }
}

fn start_command() -> Command {
    let mut command = background_process::command("systemctl");
    command.args(["--user", "start", "--no-block", UNIT]);
    command
}

fn run(mut command: Command, timeout: Duration) -> bool {
    let Ok(mut child) = command
        .stdin(Stdio::null())
        .stdout(Stdio::null())
        .stderr(Stdio::null())
        .spawn()
    else {
        return false;
    };
    let deadline = Instant::now() + timeout;
    loop {
        match child.try_wait() {
            Ok(Some(status)) => return status.success(),
            Ok(None) if Instant::now() < deadline => {
                std::thread::sleep(Duration::from_millis(10));
            }
            _ => {
                let _ = child.kill();
                let _ = child.wait();
                return false;
            }
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn requests_only_the_user_fork_unit_without_waiting_for_its_build() {
        let command = start_command();
        assert_eq!(command.get_program(), "systemctl");
        assert_eq!(
            command.get_args().collect::<Vec<_>>(),
            [
                "--user",
                "start",
                "--no-block",
                "hex-desktop-update.service"
            ]
        );
    }

    #[test]
    fn reports_refusal_and_bounds_a_stalled_service_manager() {
        assert!(run(
            background_process::command("true"),
            Duration::from_secs(1)
        ));
        assert!(!run(
            background_process::command("false"),
            Duration::from_secs(1)
        ));
        let mut stalled = background_process::command("sleep");
        stalled.arg("30");
        let started = Instant::now();
        assert!(!run(stalled, Duration::from_millis(20)));
        assert!(started.elapsed() < Duration::from_secs(2));
    }

    #[test]
    fn refresh_reports_the_request_result_and_never_runs_the_real_unit() {
        for (success, expected) in [
            (true, DesktopUpdateStatus::Current),
            (false, DesktopUpdateStatus::Failed),
        ] {
            let worker = std::thread::spawn(move || success);
            while !worker.is_finished() {
                std::thread::yield_now();
            }
            let mut updater = ForkUpdater {
                worker: Some(worker),
                status: DesktopUpdateStatus::Checking,
            };
            updater.request(); // Repeated clicks cannot start a second worker.
            updater.refresh();
            assert_eq!(updater.status(), expected);
            assert!(updater.worker.is_none());
        }
        assert!(ForkUpdater::detect(&DesktopUpdateStatus::SourceBuild).is_none());
    }
}

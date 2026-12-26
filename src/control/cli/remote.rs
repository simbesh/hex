use super::{EXIT_REFUSED, RemoteCli};

/// Exits with `code` once stdout is flushed.
pub(super) fn run(command: RemoteCli) -> u8 {
    match remote_command(command) {
        Ok(code) => code,
        Err(error) => {
            eprintln!("{error:#}");
            EXIT_REFUSED
        }
    }
}

fn remote_command(command: RemoteCli) -> color_eyre::Result<u8> {
    use crate::remote::pairing;
    match command {
        RemoteCli::Pair { address, listen } => {
            color_eyre::eyre::ensure!(
                crate::labs::remote_devices(),
                "Enable Labs > Remote devices first: hex settings set labs.remote_devices true"
            );
            let address = pairing::validate_address(&address)?;
            let restart = pairing::configure(
                address.as_str(),
                &listen.unwrap_or(pairing::listen_address()?).to_string(),
            )?;
            let code = pairing::issue_pairing_code()?;
            let port = pairing::port();
            let link = pairing::pairing_link(address.as_str(), &code)?;
            println!(
                "Scan with Hex on your device to pair with {}:",
                pairing::machine_label()
            );
            println!();
            println!("{}", pairing_qr(&link)?);
            println!("Or enter:");
            println!("  Address  {address}");
            println!("  Code     {}-{}", &code[..6], &code[6..]);
            println!();
            println!("The code works once, for five minutes.");
            println!("{link}");
            if restart {
                println!();
                println!("Restart Hex to start serving devices (hex restart).");
            }
            println!(
                "Remote listener: {}:{port}. Restart Hex after changing the bind address.",
                pairing::listen_address()?
            );
            println!(
                "Use your existing LAN, VPN or HTTPS proxy. Hex does not manage your network."
            );
            Ok(0)
        }
        RemoteCli::Devices => {
            let devices = pairing::devices()?;
            if devices.is_empty() {
                println!("No paired devices.");
            }
            for device in devices {
                println!("{}  {}", device.id, device.label);
            }
            Ok(0)
        }
        RemoteCli::Revoke { id } => {
            if pairing::revoke(&id)? {
                println!("Unpaired {id}.");
                Ok(0)
            } else {
                eprintln!("No paired device {id}.");
                Ok(EXIT_REFUSED)
            }
        }
        RemoteCli::Disable => {
            pairing::set_enabled(false)?;
            println!("The paired-device listener turns off when Hex restarts.");
            Ok(0)
        }
    }
}

/// Half-height blocks keep the code small enough for a terminal; dark modules print as
/// light so phones read it on the usual dark terminal background.
fn pairing_qr(link: &str) -> color_eyre::Result<String> {
    use qrcode::render::unicode::Dense1x2;
    Ok(qrcode::QrCode::new(link)?
        .render::<Dense1x2>()
        .dark_color(Dense1x2::Light)
        .light_color(Dense1x2::Dark)
        .quiet_zone(true)
        .build())
}

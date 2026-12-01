//! The response is on the wire (including EOF) before any usage persistence.
use std::net::{Shutdown, TcpStream};

use super::super::{HttpResponse, write_response};

pub(super) fn respond(connection: &mut TcpStream, response: HttpResponse, device_id: &str) {
    let success = response.status == 200;
    let delivered = write_response(connection, response).is_ok();
    sent(connection, device_id, success && delivered);
}

pub(super) fn sent(connection: &TcpStream, device_id: &str, delivered: bool) {
    after_send(connection, delivered, || {
        if let Err(error) =
            crate::remote::pairing::record_usage(device_id, crate::desktop::events::now_ms())
        {
            tracing::warn!(%error, "could not record remote device usage");
        }
    });
}

fn after_send(connection: &TcpStream, delivered: bool, record: impl FnOnce()) {
    // NDJSON clients may wait for EOF, not just the terminal line. Sending FIN
    // here prevents even a blocked file lock/fsync from delaying their result.
    let _ = connection.shutdown(Shutdown::Write);
    if delivered {
        record();
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::io::{Read, Write};
    use std::net::TcpListener;
    use std::sync::mpsc;
    use std::time::Duration;

    #[test]
    fn remote_result_and_eof_arrive_before_bookkeeping_can_finish() {
        let listener = TcpListener::bind("127.0.0.1:0").unwrap();
        let mut client = TcpStream::connect(listener.local_addr().unwrap()).unwrap();
        client
            .set_read_timeout(Some(Duration::from_secs(2)))
            .unwrap();
        let (mut server, _) = listener.accept().unwrap();
        let (release, blocked) = mpsc::channel();
        let worker = std::thread::spawn(move || {
            server.write_all(b"transcription\n").unwrap();
            after_send(&server, true, || {
                blocked.recv_timeout(Duration::from_secs(3)).unwrap()
            });
        });
        let mut text = String::new();
        client.read_to_string(&mut text).unwrap();
        assert_eq!(text, "transcription\n");
        release.send(()).unwrap();
        worker.join().unwrap();
    }

    #[test]
    fn remote_failed_delivery_does_not_record_usage() {
        let listener = TcpListener::bind("127.0.0.1:0").unwrap();
        let _client = TcpStream::connect(listener.local_addr().unwrap()).unwrap();
        let (server, _) = listener.accept().unwrap();
        after_send(&server, false, || {
            panic!("failed responses must not count as usage")
        });
    }
}
